package com.example.springboot.service;

import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.EvidenceAssessment;
import com.example.springboot.dto.EvidenceDecision;
import com.example.springboot.dto.RetrievalResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * 证据门禁：判断本次检索结果能否支撑可靠回答。
 *
 * <p>为什么需要独立一层：{@link RetrievalService} 只负责「召回 + 如实记录来源状态」，
 * 它不知道上层要不要、能不能据此回答；如果让编排层直接用 {@code score} 比大小来决定，
 * 就会把「召回分数」误当成「答案正确概率」，也会让 FAQ 的 1.0、模板的加权分、
 * 图谱的 null 三种含义完全不同的分数被放在同一把尺子上比较。
 *
 * <p>判断规则（按顺序短路，先命中者生效）：
 * <ol>
 *   <li><b>已有完整答案</b> → {@link EvidenceDecision#DIRECT}。FAQ 精确命中、模板命中、
 *       图谱三元组拼句这三种情况在第二阶段均已验收为直接回答，本阶段<b>不改变</b>该行为，
 *       也不为了「多调用模型」把它们降级成生成；</li>
 *   <li><b>来源失效且没有可用证据</b> → {@link EvidenceDecision#SOURCE_FAILURE}，
 *       属于系统故障，不能表述成「知识库没有」；</li>
 *   <li><b>存在相互矛盾证据</b> → {@link EvidenceDecision#INSUFFICIENT}。同一主语+关系出现
 *       不同结论时，生成模型很可能「挑一个说出来」，等于用模型掩盖数据冲突，因此禁止生成；</li>
 *   <li><b>有效证据 ≥ {@value #MIN_ACCEPTED_EVIDENCE} 条</b> → {@link EvidenceDecision#GENERATE}；
 *       其中「模板命中」单独放宽为 1 条（模板命中即找到标准问法的人工答案，无需交叉校核），
 *       否则模板不再写直答后，这类问题会从「有答案」直接退化成「证据不足」；</li>
 *   <li>其余情况 → {@link EvidenceDecision#INSUFFICIENT}。</li>
 * </ol>
 *
 * <p>关于阈值的诚实说明：{@code MIN_ACCEPTED_EVIDENCE} 与 {@code MAX_ACCEPTED_EVIDENCE}
 * 是<b>初始配置</b>（依据：无直接答案时单条证据无法交叉校核模型输出；模型输入需有界），
 * <b>没有</b>经过实验标定，不得声称已通过数据验证。本阶段刻意不设「全局分数阈值」，
 * 因为三个来源的分数语义不可比：FAQ 的 1.0 表示「问题完全相同」，模板分是词权重累加，
 * 图谱则根本没有召回分数（null）。因此只沿用检索层已生效的模板阈值 0.6 做一次防御性校验。
 */
@Service
public class EvidenceGateService {

  /** 原因编码：已有可直接使用的标准答案（FAQ / 模板）。 */
  public static final String REASON_DIRECT_STANDARD_ANSWER = "DIRECT_STANDARD_ANSWER";

  /** 原因编码：已有可直接使用的图谱三元组答案。 */
  public static final String REASON_DIRECT_GRAPH_EVIDENCE = "DIRECT_GRAPH_EVIDENCE";

  /** 原因编码：无完整答案但证据充分，允许基于证据生成。 */
  public static final String REASON_SUFFICIENT_EVIDENCE = "SUFFICIENT_EVIDENCE";

  /** 原因编码：本次检索没有任何证据。 */
  public static final String REASON_NO_EVIDENCE = "NO_EVIDENCE";

  /** 原因编码：有证据但不足以支撑可靠生成。 */
  public static final String REASON_NOT_ENOUGH_EVIDENCE = "NOT_ENOUGH_EVIDENCE";

  /** 原因编码：证据相互矛盾。 */
  public static final String REASON_CONFLICTING_EVIDENCE = "CONFLICTING_EVIDENCE";

  /** 原因编码：检索来源失效。 */
  public static final String REASON_SOURCE_FAILURE = "SOURCE_FAILURE";

  /** 拒绝原因：证据 ID 缺失（无法被引用，也无法审计）。 */
  public static final String REJECT_INVALID_EVIDENCE_ID = "INVALID_EVIDENCE_ID";

  /** 拒绝原因：来源 ID 缺失（无法回溯真实记录）。 */
  public static final String REJECT_INVALID_SOURCE_ID = "INVALID_SOURCE_ID";

  /** 拒绝原因：内容为空。 */
  public static final String REJECT_EMPTY_CONTENT = "EMPTY_CONTENT";

  /** 拒绝原因：内容过短，无法构成可核验依据。 */
  public static final String REJECT_CONTENT_TOO_SHORT = "CONTENT_TOO_SHORT";

  /** 拒绝原因：来源类型不在本阶段支持的三个知识源内。 */
  public static final String REJECT_UNKNOWN_SOURCE = "UNKNOWN_SOURCE";

  /** 拒绝原因：模板召回分数低于检索层阈值（防御性校验）。 */
  public static final String REJECT_SCORE_BELOW_THRESHOLD = "SCORE_BELOW_THRESHOLD";

  /** 拒绝原因：与已接受证据内容重复。 */
  public static final String REJECT_DUPLICATE_CONTENT = "DUPLICATE_CONTENT";

  /** 拒绝原因：超出单轮可接受证据上限。 */
  public static final String REJECT_EXCEEDS_LIMIT = "EXCEEDS_LIMIT";

  /** 单轮交给下游（含模型）的证据上限，初始配置，未做实验标定。 */
  public static final int MAX_ACCEPTED_EVIDENCE = 6;

  /** 无直接答案时最少需要的有效证据条数，初始配置，未做实验标定。 */
  public static final int MIN_ACCEPTED_EVIDENCE = 2;

  /** 证据内容最短长度（去空白后），低于此值视为无可核验内容。 */
  public static final int MIN_CONTENT_LENGTH = 2;

  /** 与检索层一致的模板命中阈值，不擅自调整。 */
  private static final double TEMPLATE_MATCH_THRESHOLD = 0.6;

  /** 图谱快照格式：(主语)-[关系]->(宾语)，用于识别「同一主语+关系的不同结论」。 */
  private static final Pattern GRAPH_SNAPSHOT = Pattern.compile("^\\(([^)]+)\\)-\\[([^\\]]+)]->\\(([^)]+)\\)$");

  /** 支持的来源类型（本阶段仅 FAQ / TEMPLATE / GRAPH）。 */
  private static final Set<String> SUPPORTED_SOURCES = Set.of(RetrievalService.SOURCE_FAQ,
      RetrievalService.SOURCE_TEMPLATE, RetrievalService.SOURCE_GRAPH);

  /**
   * 评估一份检索结果。
   *
   * @param retrieved 检索层结果，可为 null（视为无证据）
   * @return 评估结果，永不为 null
   */
  public EvidenceAssessment assess(RetrievalResult retrieved) {
    EvidenceAssessment assessment = new EvidenceAssessment();
    if (retrieved == null) {
      assessment.setDecision(EvidenceDecision.INSUFFICIENT);
      assessment.setReason(REASON_NO_EVIDENCE);
      assessment.setDetail("检索结果为空");
      return assessment;
    }

    List<Evidence> raw = retrieved.getEvidence();
    Filtered filtered = filter(raw);
    assessment.setEvidenceCount(raw.size());
    assessment.setAcceptedEvidenceIds(filtered.acceptedIds);
    assessment.setRejectedEvidenceIds(filtered.rejectedIds);
    assessment.setRejectionReasons(filtered.rejectionReasons);
    assessment.setConflictDetected(hasConflict(filtered.accepted));

    // 1) 已有完整答案：保持第二阶段的 DIRECT 行为，不调用模型。
    if (retrieved.hasDirectAnswer()) {
      assessment.setDecision(EvidenceDecision.DIRECT);
      assessment.setSufficient(true);
      assessment.setReason(RetrievalService.SOURCE_GRAPH.equals(retrieved.getAnswerSourceType())
          ? REASON_DIRECT_GRAPH_EVIDENCE
          : REASON_DIRECT_STANDARD_ANSWER);
      assessment.setDetail("存在可直接使用的完整答案，直接回答，不调用模型");
      return assessment;
    }

    // 2) 来源失效且无可信证据：系统故障，不是「没有知识」。
    if (retrieved.isAnySourceFailed() && filtered.accepted.isEmpty()) {
      assessment.setDecision(EvidenceDecision.SOURCE_FAILURE);
      assessment.setSufficient(false);
      assessment.setReason(REASON_SOURCE_FAILURE);
      assessment.setDetail("检索来源失效且没有可用证据：" + String.join("、",
          retrieved.failedSourceTypes()));
      return assessment;
    }

    // 3) 证据相互矛盾：禁止据此生成确定事实。
    if (assessment.isConflictDetected()) {
      assessment.setDecision(EvidenceDecision.INSUFFICIENT);
      assessment.setSufficient(false);
      assessment.setReason(REASON_CONFLICTING_EVIDENCE);
      assessment.setDetail("证据之间存在相互矛盾的结论，不生成确定事实");
      return assessment;
    }

    // 4) 证据充分且没有完整答案：允许基于证据生成。
    if (filtered.accepted.size() >= requiredEvidenceCount(filtered.accepted)) {
      assessment.setDecision(EvidenceDecision.GENERATE);
      assessment.setSufficient(true);
      assessment.setReason(REASON_SUFFICIENT_EVIDENCE);
      assessment.setDetail("没有完整标准答案，但有效证据 " + filtered.accepted.size() + " 条，可基于证据生成");
      return assessment;
    }

    // 5) 其余：证据不足，禁止自由生成事实。
    assessment.setDecision(EvidenceDecision.INSUFFICIENT);
    assessment.setSufficient(false);
    assessment.setReason(raw.isEmpty() ? REASON_NO_EVIDENCE : REASON_NOT_ENOUGH_EVIDENCE);
    assessment.setDetail(raw.isEmpty() ? "本次检索没有任何证据"
        : "有效证据不足（" + filtered.accepted.size() + " 条），不生成确定事实");
    return assessment;
  }

  /**
   * 生成一轮回答所需的最少有效证据条数。
   *
   * <p>默认 {@value #MIN_ACCEPTED_EVIDENCE} 条：单条证据无法交叉校核模型输出。
   * 例外是<b>模板命中</b>——模板命中的语义是「已定位到该问题的标准问法及其人工维护的答案」，
   * 与 FAQ 属于同一类权威依据，本身即为完整答案，不需要交叉校核。
   * 若不放开这一条，模板不再写 directAnswer 之后（见 {@code RetrievalService#retrieveTemplate}），
   * 「计算机由什么组成」这类只有模板命中的问题会从「有答案」直接退化成「证据不足」。
   */
  private int requiredEvidenceCount(List<Evidence> accepted) {
    for (Evidence evidence : accepted) {
      if (evidence != null
          && RetrievalService.SOURCE_TEMPLATE.equals(evidence.getSourceType())) {
        return 1;
      }
    }
    return MIN_ACCEPTED_EVIDENCE;
  }

  /**
   * 过滤不可用证据：只保留「来源真实 + 内容可用 + 不与前序重复 + 未超上限」的证据。
   * <p>过滤是保守的：宁可少给模型一条证据，也不让不可核验的内容进入生成。
   */
  private Filtered filter(List<Evidence> raw) {
    Filtered filtered = new Filtered();
    Set<String> seenContent = new LinkedHashSet<>();
    for (int index = 0; index < raw.size(); index++) {
      Evidence evidence = raw.get(index);
      String key = evidence == null || isBlank(evidence.getEvidenceId())
          ? "INDEX#" + index
          : evidence.getEvidenceId();

      String reason = rejectionReason(evidence, seenContent, filtered.accepted.size());
      if (reason != null) {
        filtered.rejectedIds.add(key);
        filtered.rejectionReasons.put(key, reason);
        continue;
      }
      filtered.accepted.add(evidence);
      filtered.acceptedIds.add(evidence.getEvidenceId());
      seenContent.add(normalize(evidence.getContent()));
    }
    return filtered;
  }

  private String rejectionReason(Evidence evidence, Set<String> seenContent, int acceptedCount) {
    if (evidence == null) {
      return REJECT_EMPTY_CONTENT;
    }
    if (isBlank(evidence.getEvidenceId())) {
      return REJECT_INVALID_EVIDENCE_ID;
    }
    if (isBlank(evidence.getSourceId())) {
      return REJECT_INVALID_SOURCE_ID;
    }
    if (isBlank(evidence.getContent())) {
      return REJECT_EMPTY_CONTENT;
    }
    if (normalize(evidence.getContent()).length() < MIN_CONTENT_LENGTH) {
      return REJECT_CONTENT_TOO_SHORT;
    }
    if (!SUPPORTED_SOURCES.contains(evidence.getSourceType())) {
      return REJECT_UNKNOWN_SOURCE;
    }
    if (RetrievalService.SOURCE_TEMPLATE.equals(evidence.getSourceType())
        && evidence.getScore() != null
        && evidence.getScore() < TEMPLATE_MATCH_THRESHOLD) {
      return REJECT_SCORE_BELOW_THRESHOLD;
    }
    if (seenContent.contains(normalize(evidence.getContent()))) {
      return REJECT_DUPLICATE_CONTENT;
    }
    if (acceptedCount >= MAX_ACCEPTED_EVIDENCE) {
      return REJECT_EXCEEDS_LIMIT;
    }
    return null;
  }

  /**
   * 矛盾检测：同一主语+关系给出不同结论，或同一问题的同一来源给出不同答案。
   *
   * <p>只比较同类型证据，不跨来源比较：FAQ 同一问题的标准答案与图谱三元组本来就是
   * 「标准问法」和「结构化事实」两种表述，跨源文本差异不等于事实冲突。
   */
  private boolean hasConflict(List<Evidence> accepted) {
    Map<String, String> byKey = new LinkedHashMap<>();
    for (Evidence evidence : accepted) {
      String key = conflictKey(evidence);
      if (key == null) {
        continue;
      }
      String content = normalize(evidence.getContent());
      String previous = byKey.putIfAbsent(key, content);
      if (previous != null && !previous.equals(content)) {
        return true;
      }
    }
    return false;
  }

  private String conflictKey(Evidence evidence) {
    String type = evidence.getSourceType();
    if (RetrievalService.SOURCE_GRAPH.equals(type)) {
      if (evidence.getSourceSnapshot() == null) {
        return null;
      }
      Matcher matcher = GRAPH_SNAPSHOT.matcher(evidence.getSourceSnapshot().trim());
      if (!matcher.matches()) {
        return null;
      }
      return "GRAPH|" + matcher.group(1).trim() + "|" + matcher.group(2).trim();
    }
    if (RetrievalService.SOURCE_FAQ.equals(type)) {
      return "FAQ|" + evidence.getSourceId().trim();
    }
    if (RetrievalService.SOURCE_TEMPLATE.equals(type)) {
      // 模板 sourceId 形如「questionId#指纹」；同一 questionId 的不同答案即为冲突。
      String sourceId = evidence.getSourceId().trim();
      int hashIndex = sourceId.indexOf('#');
      return "TEMPLATE|" + (hashIndex > 0 ? sourceId.substring(0, hashIndex) : sourceId);
    }
    return null;
  }

  private static String normalize(String text) {
    return text == null ? "" : text.replaceAll("\\s+", "").trim();
  }

  private static boolean isBlank(String value) {
    return value == null || value.trim().isEmpty();
  }

  /** 过滤中间结果。 */
  private static final class Filtered {

    private final List<Evidence> accepted = new ArrayList<>();
    private final List<String> acceptedIds = new ArrayList<>();
    private final List<String> rejectedIds = new ArrayList<>();
    private final Map<String, String> rejectionReasons = new LinkedHashMap<>();
  }
}
