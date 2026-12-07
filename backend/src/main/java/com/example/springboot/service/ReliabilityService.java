package com.example.springboot.service;

import com.example.springboot.dao.ModelCallEventMapper;
import com.example.springboot.entity.ModelCallEvent;
import com.example.springboot.model.ModelClient;
import com.example.springboot.model.ModelErrorType;
import com.example.springboot.model.ModelMode;
import com.example.springboot.model.ModelProperties;
import com.example.springboot.model.ModelRequest;
import com.example.springboot.model.ModelResult;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.LocalDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 可靠性层（M4）：模型调用的异常分类、有限重试、预算控制与脱敏审计。
 *
 * <p><b>重试策略（刻意保守）</b>：
 * <ul>
 *   <li>只重试<b>临时故障</b>：超时、网络连接失败、429 限流、5xx；</li>
 *   <li>最多重试 {@value #MAX_RETRIES} 次（即使配置更大也不会超过该值）；</li>
 *   <li>重试受<b>总耗时预算</b>约束：剩余预算不足一次调用时立即停止，
 *       绝不允许「为了重试」把请求拖过预算；</li>
 *   <li>鉴权失败（401/403）、非法响应结构、伪造引用<b>不重试</b>：
 *       重试不会改变结果，只会放大错误与耗时。</li>
 * </ul>
 *
 * <p><b>审计边界</b>：只写 {@code model_call_event}，字段限定为状态、耗时、失败分类、
 * 重试次数、降级标记；<b>不写</b> API Key、JWT、提示词、用户问题或回答全文。
 * 审计写库失败只告警，绝不影响问答主流程。
 */
@Service
public class ReliabilityService {

  private static final Logger log = LoggerFactory.getLogger(ReliabilityService.class);

  /** 硬上限：最多重试 1 次（任务书要求「最多一次」）。 */
  public static final int MAX_RETRIES = 1;

  /** 单次重试前的最小等待（毫秒），用于避开瞬时抖动。 */
  private static final long RETRY_BACKOFF_MS = 150L;

  /** 剩余预算低于该值时不再重试（毫秒）。 */
  private static final long MIN_RETRY_BUDGET_MS = 100L;

  private final ModelCallEventMapper eventMapper;

  public ReliabilityService(ModelCallEventMapper eventMapper) {
    this.eventMapper = eventMapper;
  }

  /**
   * 执行模型调用（含有限重试）。
   *
   * @param client    模型实现
   * @param request   调用输入
   * @param properties 配置（预算、最大重试）
   * @return 调用结果与重试次数；永不为 null
   */
  public Attempt call(ModelClient client, ModelRequest request, ModelProperties properties) {
    long startedAt = System.nanoTime();
    long budgetMs = Math.max(0L, properties == null ? 0L : properties.effectiveTimeoutMs());
    int allowedRetries = Math.min(MAX_RETRIES,
        properties == null ? MAX_RETRIES : Math.max(0, properties.getMaxRetries()));

    ModelResult result = safeCall(client, request);
    int retries = 0;
    while (retries < allowedRetries && isRetryable(result) && hasBudget(startedAt, budgetMs)) {
      sleepBeforeRetry(startedAt, budgetMs);
      retries++;
      log.info("[可靠性] 可重试故障 {}，进行第 {} 次重试，requestId={}",
          result.getErrorType(), retries, request.getRequestId());
      result = safeCall(client, request);
    }
    long elapsedMs = elapsed(startedAt);
    return new Attempt(result, retries, elapsedMs, budgetMs);
  }

  /**
   * 记录一次调用结果（脱敏）。
   *
   * @param attempt         调用结果
   * @param requestId       请求标识（非用户内容）
   * @param sessionId       会话标识，可为 null
   * @param provider        适配器名（disabled / mock / 真实供应商）
   * @param fallbackUsed    是否触发了本地知识回退
   * @param degradedSources 本轮不可用的知识源
   */
  public void record(Attempt attempt, String requestId, String sessionId, String provider,
      boolean fallbackUsed, List<String> degradedSources) {
    if (attempt == null || attempt.result() == null) {
      return;
    }
    ModelResult result = attempt.result();
    ModelCallEvent event = new ModelCallEvent();
    event.setRequestId(truncate(requestId, 64));
    event.setSessionId(truncate(sessionId, 36));
    event.setProvider(truncate(provider == null || provider.isBlank() ? "unknown" : provider, 32));
    event.setModelMode(result.getModelMode() == null ? ModelMode.DISABLED.name()
        : result.getModelMode().name());
    event.setStatus(result.isSuccess() ? "SUCCESS"
        : (result.getErrorType() == ModelErrorType.DISABLED ? "DISABLED" : "FAILED"));
    event.setErrorType(result.getErrorType() == null ? null : result.getErrorType().name());
    event.setUpstreamStatus(result.getUpstreamStatus());
    event.setLatencyMs((int) Math.min(Integer.MAX_VALUE, attempt.totalLatencyMs()));
    event.setRetryCount(attempt.retryCount());
    event.setFallbackUsed(fallbackUsed);
    event.setDegradedSources(degradedSources == null || degradedSources.isEmpty() ? null
        : truncate(String.join(",", degradedSources), 120));
    event.setCreatedAt(LocalDateTime.now());
    try {
      eventMapper.insert(event);
    } catch (RuntimeException e) {
      // 审计失败不能影响问答：只记录异常类型，不输出任何请求内容。
      log.warn("[可靠性] 调用事件写入失败（不影响问答）：{}", e.getClass().getSimpleName());
    }
  }

  /** 是否属于可重试的临时故障。 */
  public static boolean isRetryable(ModelResult result) {
    if (result == null || result.isSuccess() || result.getErrorType() == null) {
      return false;
    }
    return switch (result.getErrorType()) {
      case TIMEOUT, RATE_LIMITED, UPSTREAM_SERVER_ERROR, NETWORK_ERROR -> true;
      default -> false;
    };
  }

  /** 是否鉴权失败（不得重试，也不得伪装成「知识不足」）。 */
  public static boolean isAuthFailure(ModelResult result) {
    return result != null && result.getErrorType() == ModelErrorType.AUTH_FAILED;
  }

  /** 把实现方抛出的异常归类为稳定的错误类型（不保留堆栈与消息内容）。 */
  public static ModelErrorType classify(Throwable throwable) {
    if (throwable == null) {
      return ModelErrorType.UNKNOWN;
    }
    Throwable cause = throwable;
    for (int depth = 0; depth < 5 && cause != null; depth++) {
      if (cause instanceof SocketTimeoutException || cause instanceof InterruptedIOException) {
        return ModelErrorType.TIMEOUT;
      }
      if (cause instanceof ConnectException || cause instanceof NoRouteToHostException
          || cause instanceof UnknownHostException) {
        return ModelErrorType.NETWORK_ERROR;
      }
      cause = cause.getCause() == cause ? null : cause.getCause();
    }
    return ModelErrorType.UNKNOWN;
  }

  /** 调用实现方；任何异常都转成失败结果，绝不让异常冒泡成 500。 */
  private ModelResult safeCall(ModelClient client, ModelRequest request) {
    if (client == null || request == null) {
      return ModelResult.failure(ModelMode.DISABLED, ModelErrorType.NO_EVIDENCE,
          "调用输入为空，拒绝调用", 0L, null);
    }
    long startedAt = System.nanoTime();
    try {
      ModelResult result = client.generate(request);
      if (result == null) {
        return ModelResult.failure(ModelMode.DISABLED, ModelErrorType.EMPTY_RESPONSE,
            "实现返回 null", elapsed(startedAt), null);
      }
      return result;
    } catch (RuntimeException e) {
      ModelErrorType type = classify(e);
      log.warn("[可靠性] 模型调用异常，归类={}，requestId={}", type, request.getRequestId());
      return ModelResult.failure(ModelMode.DISABLED, type, "调用异常：" + type,
          elapsed(startedAt), null);
    }
  }

  private boolean hasBudget(long startedAt, long budgetMs) {
    if (budgetMs <= 0) {
      return false;
    }
    return budgetMs - elapsed(startedAt) > MIN_RETRY_BUDGET_MS;
  }

  private void sleepBeforeRetry(long startedAt, long budgetMs) {
    long remaining = budgetMs - elapsed(startedAt);
    long sleep = Math.min(RETRY_BACKOFF_MS, Math.max(0L, remaining / 4));
    if (sleep <= 0) {
      return;
    }
    try {
      Thread.sleep(sleep);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static long elapsed(long startedAt) {
    return Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
  }

  private String truncate(String value, int max) {
    if (value == null) {
      return null;
    }
    return value.length() <= max ? value : value.substring(0, max);
  }

  /**
   * 一次带重试的调用结果。
   *
   * @param result          最终结果
   * @param retryCount      实际重试次数
   * @param totalLatencyMs  总耗时（含重试与等待）
   * @param budgetMs        本次预算
   */
  public record Attempt(ModelResult result, int retryCount, long totalLatencyMs, long budgetMs) {

    public boolean exhaustedRetries() {
      return retryCount >= MAX_RETRIES;
    }
  }
}
