package com.example.springboot.dto;

/**
 * 统一证据对象。
 *
 * <p>硬性约束（违反即为缺陷）：
 * <ul>
 *   <li>{@code sourceId} 只能来自真实数据库记录或真实图谱标识，禁止编造；</li>
 *   <li>{@code score} 是<b>召回分数</b>，不是「答案正确概率」，无真实评分时必须留空；</li>
 *   <li>{@code content} 必须是本轮实际检索到、可直接用于回答的知识内容，不允许为空；</li>
 *   <li>{@code evidenceId} 是<b>响应内</b>的稳定标识（由来源与内容派生），不是业务主键。</li>
 * </ul>
 *
 * <p>本阶段三个知识源都没有版本列，因此 {@code sourceVersion} 统一留空并在阶段报告中说明；
 * 该字段预留给后续文档切片版本使用，不为了「填满结构」而编造版本号。
 */
public class Evidence {

  /** 响应内证据标识，例如 EV-1f3a…（非业务 ID）。 */
  private String evidenceId;

  /** 来源类型：FAQ / TEMPLATE / GRAPH。 */
  private String sourceType;

  /** 真实来源标识：FAQ 为 question.id；模板为 questionId + 模板内容指纹；图谱为节点 bid + 关系 elementId。 */
  private String sourceId;

  /** 实际用于回答的知识内容（非空）。 */
  private String content;

  /** 召回分数，无真实评分时为 null。 */
  private Double score;

  /** 检索方式，例如 MYSQL_FAQ_EXACT / MYSQL_TEMPLATE_WEIGHTED / NEO4J_ONE_HOP。 */
  private String retrievalMethod;

  /** 来源版本；本阶段三个来源均无版本列，统一为 null。 */
  private String sourceVersion;

  /** 证据获取时间（ISO-8601 带时区偏移，Asia/Shanghai）。 */
  private String retrievedAt;

  /** 来源原始快照：模板场景保留实际模板文本，图谱场景保留三元组原文，FAQ 场景保留标准问法。 */
  private String sourceSnapshot;

  /**
   * 图谱三元组（M3）。仅当 {@code sourceType=GRAPH} 时存在，其它来源为 null。
   *
   * <p>单独用结构化字段承载，而不是让调用方再解析 {@code sourceSnapshot}：
   * 快照是给人看的，三元组是给程序核对「主语/关系/宾语是否真实」用的。
   */
  private GraphTriple triple;

  public Evidence() {
  }

  public Evidence(String evidenceId, String sourceType, String sourceId, String content,
      Double score, String retrievalMethod, String sourceVersion, String retrievedAt,
      String sourceSnapshot) {
    this.evidenceId = evidenceId;
    this.sourceType = sourceType;
    this.sourceId = sourceId;
    this.content = content;
    this.score = score;
    this.retrievalMethod = retrievalMethod;
    this.sourceVersion = sourceVersion;
    this.retrievedAt = retrievedAt;
    this.sourceSnapshot = sourceSnapshot;
  }

  public String getEvidenceId() {
    return evidenceId;
  }

  public void setEvidenceId(String evidenceId) {
    this.evidenceId = evidenceId;
  }

  public String getSourceType() {
    return sourceType;
  }

  public void setSourceType(String sourceType) {
    this.sourceType = sourceType;
  }

  public String getSourceId() {
    return sourceId;
  }

  public void setSourceId(String sourceId) {
    this.sourceId = sourceId;
  }

  public String getContent() {
    return content;
  }

  public void setContent(String content) {
    this.content = content;
  }

  public Double getScore() {
    return score;
  }

  public void setScore(Double score) {
    this.score = score;
  }

  public String getRetrievalMethod() {
    return retrievalMethod;
  }

  public void setRetrievalMethod(String retrievalMethod) {
    this.retrievalMethod = retrievalMethod;
  }

  public String getSourceVersion() {
    return sourceVersion;
  }

  public void setSourceVersion(String sourceVersion) {
    this.sourceVersion = sourceVersion;
  }

  public String getRetrievedAt() {
    return retrievedAt;
  }

  public void setRetrievedAt(String retrievedAt) {
    this.retrievedAt = retrievedAt;
  }

  public String getSourceSnapshot() {
    return sourceSnapshot;
  }

  public void setSourceSnapshot(String sourceSnapshot) {
    this.sourceSnapshot = sourceSnapshot;
  }

  public GraphTriple getTriple() {
    return triple;
  }

  public void setTriple(GraphTriple triple) {
    this.triple = triple;
  }
}
