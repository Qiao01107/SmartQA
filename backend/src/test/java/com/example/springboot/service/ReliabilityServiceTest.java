package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.springboot.dao.ModelCallEventMapper;
import com.example.springboot.entity.ModelCallEvent;
import com.example.springboot.model.ModelClient;
import com.example.springboot.model.ModelErrorType;
import com.example.springboot.model.ModelMode;
import com.example.springboot.model.ModelProperties;
import com.example.springboot.model.ModelRequest;
import com.example.springboot.model.ModelResult;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 可靠性层单测（M4）。
 *
 * <p>验证四类规则：只重试临时故障、最多一次、受预算约束、审计脱敏；
 * 以及「审计写库失败不影响问答」这一硬要求。
 */
class ReliabilityServiceTest {

  private static ModelRequest request() {
    return new ModelRequest("req-1", "测试问题", "系统指令", List.of(), Set.of(), 1000L);
  }

  private static ModelResult timeout() {
    return ModelResult.failure(ModelMode.MOCK, ModelErrorType.TIMEOUT, "超时", 5L, null);
  }

  private static ModelResult serverError() {
    return ModelResult.failure(ModelMode.MOCK, ModelErrorType.UPSTREAM_SERVER_ERROR, "5xx", 5L, 503);
  }

  private static ModelResult success() {
    return ModelResult.success(ModelMode.MOCK, "回答", List.of("EV-1"), 5L, 200);
  }

  /** 按脚本依次返回结果的假客户端，并记录调用次数。 */
  private static final class ScriptedClient implements ModelClient {

    private final List<ModelResult> script;
    private int calls;

    private ScriptedClient(List<ModelResult> script) {
      this.script = script;
    }

    @Override
    public ModelResult generate(ModelRequest request) {
      ModelResult result = script.get(Math.min(calls, script.size() - 1));
      calls++;
      return result;
    }
  }

  @Test
  @DisplayName("临时故障（超时）：重试一次后成功，retryCount=1")
  void retryableFailureRetriesOnceThenSucceeds() {
    ScriptedClient client = new ScriptedClient(List.of(timeout(), success()));
    ReliabilityService service = new ReliabilityService(mock(ModelCallEventMapper.class));

    ReliabilityService.Attempt attempt =
        service.call(client, request(), new ModelProperties());

    assertThat(attempt.retryCount()).isEqualTo(1);
    assertThat(attempt.result().isSuccess()).isTrue();
    assertThat(client.calls).isEqualTo(2);
  }

  @Test
  @DisplayName("鉴权失败（401/403）：不重试，只调用一次")
  void authFailureIsNotRetried() {
    ScriptedClient client = new ScriptedClient(List.of(
        ModelResult.failure(ModelMode.MOCK, ModelErrorType.AUTH_FAILED, "401", 5L, 401)));
    ReliabilityService service = new ReliabilityService(mock(ModelCallEventMapper.class));

    ReliabilityService.Attempt attempt =
        service.call(client, request(), new ModelProperties());

    assertThat(attempt.retryCount()).isZero();
    assertThat(client.calls).isEqualTo(1);
    assertThat(ReliabilityService.isAuthFailure(attempt.result())).isTrue();
  }

  @Test
  @DisplayName("非法响应结构：不重试（重试不会改变结构）")
  void invalidStructureIsNotRetried() {
    ScriptedClient client = new ScriptedClient(List.of(
        ModelResult.failure(ModelMode.MOCK, ModelErrorType.INVALID_STRUCTURE, "bad", 5L, 200)));
    ReliabilityService service = new ReliabilityService(mock(ModelCallEventMapper.class));

    service.call(client, request(), new ModelProperties());

    assertThat(client.calls).isEqualTo(1);
  }

  @Test
  @DisplayName("配置允许 3 次重试也只重试 1 次（硬上限）")
  void retriesAreHardCapped() {
    ScriptedClient client = new ScriptedClient(List.of(serverError()));
    ModelProperties properties = new ModelProperties();
    properties.setMaxRetries(3);
    ReliabilityService service = new ReliabilityService(mock(ModelCallEventMapper.class));

    ReliabilityService.Attempt attempt = service.call(client, request(), properties);

    assertThat(attempt.retryCount()).isEqualTo(1);
    assertThat(client.calls).isEqualTo(2);
  }

  @Test
  @DisplayName("总耗时预算耗尽：不再重试")
  void budgetExhaustedStopsRetry() {
    ModelClient slow = new ModelClient() {
      private int calls;

      @Override
      public ModelResult generate(ModelRequest request) {
        calls++;
        try {
          Thread.sleep(1100L);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
        return timeout();
      }
    };
    ModelProperties properties = new ModelProperties();
    properties.setCallBudgetMs(1000);
    properties.setReadTimeoutMs(1000);
    ReliabilityService service = new ReliabilityService(mock(ModelCallEventMapper.class));

    long startedAt = System.nanoTime();
    ReliabilityService.Attempt attempt = service.call(slow, request(), properties);
    long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;

    assertThat(attempt.retryCount()).isZero();
    // 预算 1s，实际耗时不得因为重试而翻倍。
    assertThat(elapsedMs).isLessThan(2000L);
  }

  @Test
  @DisplayName("审计事件脱敏：只有状态/耗时/错误分类/重试/降级，不含问题或回答")
  void eventIsSanitized() {
    ModelCallEventMapper mapper = mock(ModelCallEventMapper.class);
    ReliabilityService service = new ReliabilityService(mapper);
    ScriptedClient client = new ScriptedClient(List.of(serverError()));

    ReliabilityService.Attempt attempt =
        service.call(client, request(), new ModelProperties());
    service.record(attempt, "req-1", null, "mock", true, List.of("GRAPH"));

    ArgumentCaptor<ModelCallEvent> captor = ArgumentCaptor.forClass(ModelCallEvent.class);
    verify(mapper).insert(captor.capture());
    ModelCallEvent event = captor.getValue();
    assertThat(event.getRequestId()).isEqualTo("req-1");
    assertThat(event.getProvider()).isEqualTo("mock");
    assertThat(event.getStatus()).isEqualTo("FAILED");
    assertThat(event.getErrorType()).isEqualTo(ModelErrorType.UPSTREAM_SERVER_ERROR.name());
    assertThat(event.getRetryCount()).isEqualTo(1);
    assertThat(event.isFallbackUsed()).isTrue();
    assertThat(event.getDegradedSources()).isEqualTo("GRAPH");
    // 结构上就没有问题/回答/密钥字段：用编译期类型保证，这里再断言没有把内容塞进 provider。
    assertThat(event.getProvider()).doesNotContain("测试问题");
  }

  @Test
  @DisplayName("审计写库失败：不影响问答主流程")
  void eventWriteFailureDoesNotBreakQa() {
    ModelCallEventMapper mapper = mock(ModelCallEventMapper.class);
    when(mapper.insert(any())).thenThrow(new IllegalStateException("db down"));
    ReliabilityService service = new ReliabilityService(mapper);
    ScriptedClient client = new ScriptedClient(List.of(success()));

    ReliabilityService.Attempt attempt =
        service.call(client, request(), new ModelProperties());

    service.record(attempt, "req-1", null, "mock", false, List.of());
    assertThat(attempt.result().isSuccess()).isTrue();
  }

  @Test
  @DisplayName("异常分类：SocketTimeout → TIMEOUT，ConnectException → NETWORK_ERROR")
  void classifiesExceptions() {
    assertThat(ReliabilityService.classify(new SocketTimeoutException("read timed out")))
        .isEqualTo(ModelErrorType.TIMEOUT);
    assertThat(ReliabilityService.classify(new ConnectException("connection refused")))
        .isEqualTo(ModelErrorType.NETWORK_ERROR);
    assertThat(ReliabilityService.classify(new IllegalStateException("other")))
        .isEqualTo(ModelErrorType.UNKNOWN);
  }

  @Test
  @DisplayName("客户端抛异常：转成失败结果，不让异常冒泡")
  void clientExceptionBecomesFailure() {
    ModelClient broken = new ModelClient() {
      @Override
      public ModelResult generate(ModelRequest request) {
        throw new RuntimeException(new ConnectException("connection refused"));
      }
    };
    ReliabilityService service = new ReliabilityService(mock(ModelCallEventMapper.class));

    ReliabilityService.Attempt attempt =
        service.call(broken, request(), new ModelProperties());

    assertThat(attempt.result().isSuccess()).isFalse();
    assertThat(attempt.result().getErrorType()).isEqualTo(ModelErrorType.NETWORK_ERROR);
    // 网络错误可重试，因此调用两次（首次 + 一次重试）。
    assertThat(attempt.retryCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("成功调用：不重试")
  void successIsNotRetried() {
    ScriptedClient client = new ScriptedClient(List.of(success()));
    ReliabilityService service = new ReliabilityService(mock(ModelCallEventMapper.class));

    ReliabilityService.Attempt attempt =
        service.call(client, request(), new ModelProperties());

    assertThat(attempt.retryCount()).isZero();
    assertThat(client.calls).isEqualTo(1);
  }
}
