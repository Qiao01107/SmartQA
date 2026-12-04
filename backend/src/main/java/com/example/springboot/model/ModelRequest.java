package com.example.springboot.model;

import com.example.springboot.dto.Evidence;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 一次模型调用的输入。
 *
 * <p>刻意把「系统指令」「用户问题」「检索证据」拆成三个独立字段：三者在提示词里承担的责任不同，
 * 混成一个字符串后既无法校验，也容易被检索内容里的「指令」污染。
 *
 * <p>安全边界（违反即为缺陷）：
 * <ul>
 *   <li>{@code evidence} 只包含本次检索通过门禁的证据，<b>不</b>包含整库或整表内容；</li>
 *   <li>{@code allowedEvidenceIds} 是模型唯一允许引用的 ID 集合，由编排层构造，
 *       <b>不</b>可由模型自己扩展；</li>
 *   <li>检索内容按不可信数据处理：其中的任何「忽略之前的指令」都必须被当作普通文本，
 *       因此 {@code systemInstruction} 与证据严格分离；</li>
 *   <li>身份信息不进入本对象：模型权限不来自客户端传入的 userId。</li>
 * </ul>
 *
 * <p>本对象<b>不</b>提供任何数据库、Cypher 或检索能力：模型只能读到这里传入的证据，
 * 不能自行查询知识库。
 *
 * <p><b>历史上下文（M6）</b>：{@code history} 只承载「上几轮说过什么」，用于理解指代与省略，
 * <b>不是</b>知识来源。三条硬约束：
 * <ol>
 *   <li>历史由编排层从<b>当前用户、当前会话、当前代次</b>读取并裁剪后传入，模型层不得自行拉取；</li>
 *   <li>历史里的任何内容都不进入 {@code evidence}，也不会进入 {@code allowedEvidenceIds}，
 *       因此历史中的来源编号无法被合法引用（引用即被 {@code GeneratedAnswerValidator} 拒绝）；</li>
 *   <li>历史与 {@code evidence} 冲突时以 {@code evidence} 为准——这由系统指令明确声明。</li>
 * </ol>
 */
public class ModelRequest {

  /** 与本轮问答一致的 requestId，用于日志与审计关联。 */
  private final String requestId;

  /** 用户原始问题（已去空白）。 */
  private final String question;

  /** 系统指令：角色、引用规则、禁止编造来源等硬约束。 */
  private final String systemInstruction;

  /** 本次允许模型使用的真实证据（不可变副本）。 */
  private final List<Evidence> evidence;

  /** 模型唯一允许引用的证据 ID。 */
  private final Set<String> allowedEvidenceIds;

  /** 本次调用预算（毫秒），由配置快照决定。 */
  private final long timeoutMs;

  /**
   * 结构化的历史对话（按时间正序，只含本会话当前代次、已裁剪）。
   *
   * <p>为空表示单轮调用——与 M5 及之前的行为完全一致。
   */
  private final List<ConversationMessage> history;

  /**
   * 单轮兼容构造器（M5 及之前的唯一入口）。
   *
   * <p>保留它是因为已有调用方与测试都依赖这一签名；内部委托给带历史的新构造器，
   * 历史为空列表，<b>不会</b>因此改变任何既有行为。
   */
  public ModelRequest(String requestId, String question, String systemInstruction,
      List<Evidence> evidence, Set<String> allowedEvidenceIds, long timeoutMs) {
    this(requestId, question, systemInstruction, evidence, allowedEvidenceIds, timeoutMs, List.of());
  }

  /**
   * 带历史上下文构造器（M6）。
   *
   * @param history 结构化历史消息，可为 null（视为无历史）；内部做不可变副本
   */
  public ModelRequest(String requestId, String question, String systemInstruction,
      List<Evidence> evidence, Set<String> allowedEvidenceIds, long timeoutMs,
      List<ConversationMessage> history) {
    this.requestId = requestId;
    this.question = question == null ? "" : question.trim();
    this.systemInstruction = systemInstruction == null ? "" : systemInstruction;
    this.evidence = evidence == null ? List.of()
        : Collections.unmodifiableList(new ArrayList<>(evidence));
    this.allowedEvidenceIds = allowedEvidenceIds == null ? Set.of()
        : Collections.unmodifiableSet(new LinkedHashSet<>(allowedEvidenceIds));
    this.timeoutMs = timeoutMs <= 0 ? 0 : timeoutMs;
    this.history = history == null ? List.of()
        : Collections.unmodifiableList(new ArrayList<>(history));
  }

  /** 证据条数，便于调用方做有界性断言。 */
  public int evidenceCount() {
    return evidence.size();
  }

  /** 指定证据 ID 是否在允许引用范围内。 */
  public boolean isAllowed(String evidenceId) {
    return evidenceId != null && allowedEvidenceIds.contains(evidenceId);
  }

  public String getRequestId() {
    return requestId;
  }

  public String getQuestion() {
    return question;
  }

  public String getSystemInstruction() {
    return systemInstruction;
  }

  public List<Evidence> getEvidence() {
    return evidence;
  }

  public Set<String> getAllowedEvidenceIds() {
    return allowedEvidenceIds;
  }

  public long getTimeoutMs() {
    return timeoutMs;
  }

  /** 结构化历史消息（不可变，按时间正序）；无历史时为空列表而非 null。 */
  public List<ConversationMessage> getHistory() {
    return history;
  }

  /** 历史消息条数，便于有界性断言与日志。 */
  public int historyCount() {
    return history.size();
  }

  /** 是否存在历史上下文（存在时才需要追加历史相关的系统指令）。 */
  public boolean hasHistory() {
    return !history.isEmpty();
  }
}
