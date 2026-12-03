package com.example.springboot.dto;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 证据充分性评估结果（证据门禁的产物，供编排层决策与事后审计）。
 *
 * <p>硬性约束：
 * <ul>
 *   <li>{@code acceptedEvidenceIds} 只能来自本次 {@link RetrievalResult} 中真实存在的证据，
 *       不允许出现门禁自行生成的 ID；</li>
 *   <li>{@code sufficient} 表示「可以据此给出可靠回答（直接回答或基于证据生成）」，
 *       不等价于「有召回结果」；只召回不充分时必须为 {@code false}；</li>
 *   <li>{@code reason} 是稳定的原因编码，便于测试断言与日志聚合，不写自由文本。</li>
 * </ul>
 */
public class EvidenceAssessment {

  /** 处理方式。 */
  private EvidenceDecision decision = EvidenceDecision.INSUFFICIENT;

  /** 是否可以据此给出可靠回答（含 DIRECT 与 GENERATE）。 */
  private boolean sufficient;

  /** 稳定原因编码，取值见 {@link com.example.springboot.service.EvidenceGateService} 的 REASON_* 常量。 */
  private String reason;

  /** 面向排障的中文说明（不含堆栈、SQL、连接串）。 */
  private String detail = "";

  /** 本次检索返回的证据总数（去重限量后的条数）。 */
  private int evidenceCount;

  /** 被接受、可交给下游使用的证据 ID（顺序与检索结果一致）。 */
  private List<String> acceptedEvidenceIds = new ArrayList<>();

  /** 被拒绝使用的证据 ID，顺序与检索结果一致。 */
  private List<String> rejectedEvidenceIds = new ArrayList<>();

  /** 拒绝原因：key 为证据 ID（缺失时用 INDEX#序号），value 为稳定原因编码。 */
  private Map<String, String> rejectionReasons = new LinkedHashMap<>();

  /** 是否存在相互矛盾的证据（同一主语+关系的不同结论，或同一问题的不同答案）。 */
  private boolean conflictDetected;

  public EvidenceDecision getDecision() {
    return decision;
  }

  public void setDecision(EvidenceDecision decision) {
    this.decision = decision;
  }

  public boolean isSufficient() {
    return sufficient;
  }

  public void setSufficient(boolean sufficient) {
    this.sufficient = sufficient;
  }

  public String getReason() {
    return reason;
  }

  public void setReason(String reason) {
    this.reason = reason;
  }

  public String getDetail() {
    return detail == null ? "" : detail;
  }

  public void setDetail(String detail) {
    this.detail = detail;
  }

  public int getEvidenceCount() {
    return evidenceCount;
  }

  public void setEvidenceCount(int evidenceCount) {
    this.evidenceCount = evidenceCount;
  }

  public List<String> getAcceptedEvidenceIds() {
    return acceptedEvidenceIds;
  }

  public void setAcceptedEvidenceIds(List<String> acceptedEvidenceIds) {
    this.acceptedEvidenceIds = acceptedEvidenceIds == null ? new ArrayList<>()
        : acceptedEvidenceIds;
  }

  public List<String> getRejectedEvidenceIds() {
    return rejectedEvidenceIds;
  }

  public void setRejectedEvidenceIds(List<String> rejectedEvidenceIds) {
    this.rejectedEvidenceIds = rejectedEvidenceIds == null ? new ArrayList<>()
        : rejectedEvidenceIds;
  }

  public Map<String, String> getRejectionReasons() {
    return rejectionReasons;
  }

  public void setRejectionReasons(Map<String, String> rejectionReasons) {
    this.rejectionReasons = rejectionReasons == null ? new LinkedHashMap<>()
        : rejectionReasons;
  }

  public boolean isConflictDetected() {
    return conflictDetected;
  }

  public void setConflictDetected(boolean conflictDetected) {
    this.conflictDetected = conflictDetected;
  }
}
