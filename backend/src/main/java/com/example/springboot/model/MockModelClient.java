package com.example.springboot.model;

import com.example.springboot.dto.Evidence;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 用于验证完整模型调用链路的 Mock 适配器。
 *
 * <p>设计原则（对应任务书第五部分）：
 * <ol>
 *   <li><b>回答必须来自本次请求的真实证据</b>：回答正文由 {@link ModelRequest#getEvidence()} 的
 *       content 拼接，引用的是这些证据的真实 ID。Mock 里<b>没有</b>任何硬编码的知识库答案，
 *       因此无法「伪装成检索生成」；</li>
 *   <li><b>所有结果都标 {@link ModelMode#MOCK}</b>：不冒充真实大模型输出；</li>
 *   <li><b>故障场景可确定性触发</b>：空响应、非法结构、超时、429、5xx、401/403、伪造 ID、
 *       无证据；</li>
 *   <li><b>永不静默降级</b>：本类只在显式配置 {@code llm.adapter=mock} 时装配，
 *       普通运行不会加载（见 {@link ModelConfiguration}）。</li>
 * </ol>
 *
 * <p>需要特别说明的诚实边界：{@link MockScenario#TIMEOUT} 是「可控延迟 + 超时判定」的模拟，
 * 不连接任何上游，因此它证明的是<b>编排层如何处理超时结果</b>，不能证明真实网络超时行为。
 */
public class MockModelClient implements ModelClient {

  private static final Logger log = LoggerFactory.getLogger(MockModelClient.class);

  /** Mock 回答长度上限，避免拼出超长文本。 */
  public static final int MAX_ANSWER_LENGTH = 900;

  /** 伪造引用场景使用的、肯定不存在的证据 ID。 */
  public static final String FORGED_EVIDENCE_ID = "EV-FORGED-0001";

  /** 历史复述场景使用的「历史来源编号」：不在本轮允许集合内，引用它必然被拒。 */
  public static final String HISTORY_SOURCE_ID = "EV-HISTORY-0001";

  /** 回答前缀：明确标识这是模拟生成，避免被误读为知识库原文。 */
  public static final String ANSWER_PREFIX = "根据知识库检索证据：";

  private final MockScenario scenario;

  /** 模拟延迟（毫秒）；0 表示按调用预算自动取一个很小的值。 */
  private final long simulatedDelayMs;

  public MockModelClient() {
    this(MockScenario.NORMAL);
  }

  public MockModelClient(MockScenario scenario) {
    this(scenario, 0L);
  }

  public MockModelClient(MockScenario scenario, long simulatedDelayMs) {
    this.scenario = scenario == null ? MockScenario.NORMAL : scenario;
    this.simulatedDelayMs = Math.max(0L, simulatedDelayMs);
  }

  @Override
  public ModelResult generate(ModelRequest request) {
    long startedAt = System.nanoTime();
    if (request == null || request.getEvidence().isEmpty()
        || scenario == MockScenario.NO_EVIDENCE) {
      // 没有证据就不该生成：这是设计约束，不是故障。
      return ModelResult.failure(ModelMode.MOCK, ModelErrorType.NO_EVIDENCE,
          "请求中没有可用证据，拒绝生成", elapsed(startedAt), null);
    }

    return switch (scenario) {
      case NORMAL -> normal(request, startedAt);
      case EMPTY_RESPONSE -> ModelResult.failure(ModelMode.MOCK,
          ModelErrorType.EMPTY_RESPONSE, "上游返回空内容", elapsed(startedAt), 200);
      case INVALID_STRUCTURE -> ModelResult.failure(ModelMode.MOCK,
          ModelErrorType.INVALID_STRUCTURE, "响应缺少 answer / citedEvidenceIds 字段",
          elapsed(startedAt), 200);
      case TIMEOUT -> timeout(request, startedAt);
      case RATE_LIMITED_429 -> ModelResult.failure(ModelMode.MOCK,
          ModelErrorType.RATE_LIMITED, "上游限流 429", elapsed(startedAt), 429);
      case SERVER_ERROR_5XX -> ModelResult.failure(ModelMode.MOCK,
          ModelErrorType.UPSTREAM_SERVER_ERROR, "上游服务端错误 503", elapsed(startedAt), 503);
      case AUTH_FAILED_401 -> ModelResult.failure(ModelMode.MOCK,
          ModelErrorType.AUTH_FAILED, "上游鉴权失败 401", elapsed(startedAt), 401);
      case AUTH_FAILED_403 -> ModelResult.failure(ModelMode.MOCK,
          ModelErrorType.AUTH_FAILED, "上游权限不足 403", elapsed(startedAt), 403);
      case FORGED_EVIDENCE_ID -> forgedCitation(request, startedAt);
      case NO_EVIDENCE -> ModelResult.failure(ModelMode.MOCK, ModelErrorType.NO_EVIDENCE,
          "请求中没有可用证据，拒绝生成", elapsed(startedAt), null);
      case HISTORY_AS_KNOWLEDGE -> historyAsKnowledge(request, startedAt);
    };
  }

  /** 正常场景：用真实证据拼回答、引用真实证据 ID。 */
  private ModelResult normal(ModelRequest request, long startedAt) {
    List<String> cited = new ArrayList<>();
    String answer = composeAnswer(request.getEvidence(), cited);
    long latency = elapsed(startedAt);
    log.info("[Mock模型] 生成完成，requestId={}，证据 {} 条，耗时 {}ms，modelMode=MOCK",
        request.getRequestId(), cited.size(), latency);
    return ModelResult.success(ModelMode.MOCK, answer, cited, latency, 200);
  }

  /** 伪造引用场景：正文仍来自真实证据，但引用里混入一个不存在的 ID。 */
  private ModelResult forgedCitation(ModelRequest request, long startedAt) {
    List<String> cited = new ArrayList<>();
    String answer = composeAnswer(request.getEvidence(), cited);
    cited.add(FORGED_EVIDENCE_ID);
    return ModelResult.success(ModelMode.MOCK, answer, cited, elapsed(startedAt), 200);
  }

  /**
   * 历史复述场景：无视本轮证据，直接复述历史回答并引用「历史来源编号」。
   *
   * <p>这是被<b>刻意</b>设计成必须失败的场景：只要编排层正确地把历史排除在
   * {@code allowedEvidenceIds} 之外，这条结果就会被判为伪造引用，从而不会返回给用户。
   * 它验证的是防线，而不是模型能力。
   */
  private ModelResult historyAsKnowledge(ModelRequest request, long startedAt) {
    List<String> cited = new ArrayList<>();
    StringBuilder answer = new StringBuilder("根据之前的对话：");
    for (ConversationMessage message : request.getHistory()) {
      if (message.getRole() == ConversationRole.ASSISTANT && !message.isEmpty()) {
        answer.append(message.getContent()).append('；');
        cited.add(HISTORY_SOURCE_ID);
      }
    }
    if (cited.isEmpty()) {
      // 没有历史可供复述：如实失败，不伪造。
      return ModelResult.failure(ModelMode.MOCK, ModelErrorType.NO_EVIDENCE,
          "没有可复述的历史回答", elapsed(startedAt), null);
    }
    return ModelResult.success(ModelMode.MOCK, answer.toString(), cited, elapsed(startedAt), 200);
  }

  /** 超时场景：以可控延迟模拟超过调用预算，不连接任何上游。 */
  private ModelResult timeout(ModelRequest request, long startedAt) {
    long budget = request.getTimeoutMs();
    long delay = simulatedDelayMs > 0 ? simulatedDelayMs
        : Math.min(20L, Math.max(1L, budget));
    try {
      Thread.sleep(delay);
    } catch (InterruptedException e) {
      // 保留中断标记，交由上层处理；不吞掉中断语义。
      Thread.currentThread().interrupt();
    }
    return ModelResult.failure(ModelMode.MOCK, ModelErrorType.TIMEOUT,
        "模拟超时：调用预算 " + budget + "ms", elapsed(startedAt), null);
  }

  /**
   * 用真实证据正文组织回答。
   *
   * <p>只拼接证据原文，不添加任何证据之外的事实，因此「回答有依据」这件事在 Mock 里天然成立；
   * 一旦有人把答案写死在本类里，这个不变量就被破坏——代码评审时应以此为准。
   */
  private String composeAnswer(List<Evidence> evidence, List<String> cited) {
    StringBuilder builder = new StringBuilder(ANSWER_PREFIX);
    for (Evidence item : evidence) {
      String content = item == null || item.getContent() == null ? ""
          : item.getContent().trim();
      if (content.isEmpty()) {
        continue;
      }
      String part = trimTrailingPunctuation(content);
      // 预留分隔符与句号的长度，超限就停止拼接，保证不出现「截断导致引用无依据」。
      if (builder.length() + part.length() + 2 > MAX_ANSWER_LENGTH) {
        break;
      }
      if (builder.length() > ANSWER_PREFIX.length()) {
        builder.append('；');
      }
      builder.append(part);
      cited.add(item.getEvidenceId());
    }
    return builder.append('。').toString();
  }

  private String trimTrailingPunctuation(String content) {
    return content.replaceAll("[。；;.\\s]+$", "");
  }

  private long elapsed(long startedAt) {
    return Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
  }

  public MockScenario getScenario() {
    return scenario;
  }
}
