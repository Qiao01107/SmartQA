package com.example.springboot.entity;

/**
 * 图谱三元组证据（M3 知识图谱可解释问答）。
 *
 * <p>一条证据对应 Neo4j 中的一条真实关系：{@code source — relation — target}，
 * 例如「张三 — 职称 — 教授」。标签仅用于前端展示实体类型。
 *
 * <p>注意：这是本地证据结构。对外 Evidence 字段格式后续需与 RAG 模块（成员 C）统一，
 * 届时只在返回层做字段映射，不改动本类的三元组语义。
 */
public class GraphEvidence {

  /** 起始实体标签。 */
  private String sourceLabel;

  /** 起始实体名称。 */
  private String source;

  /** 关系名称（取关系属性 name，缺失时退化为关系类型 type）。 */
  private String relation;

  /** 目标实体标签。 */
  private String targetLabel;

  /** 目标实体名称。 */
  private String target;

  public GraphEvidence() {
  }

  public GraphEvidence(String sourceLabel, String source, String relation,
      String targetLabel, String target) {
    this.sourceLabel = sourceLabel;
    this.source = source;
    this.relation = relation;
    this.targetLabel = targetLabel;
    this.target = target;
  }

  /** 三元组可读描述：source — relation — target。 */
  public String getTriple() {
    return source + " — " + relation + " — " + target;
  }

  public String getSourceLabel() {
    return sourceLabel;
  }

  public void setSourceLabel(String sourceLabel) {
    this.sourceLabel = sourceLabel;
  }

  public String getSource() {
    return source;
  }

  public void setSource(String source) {
    this.source = source;
  }

  public String getRelation() {
    return relation;
  }

  public void setRelation(String relation) {
    this.relation = relation;
  }

  public String getTargetLabel() {
    return targetLabel;
  }

  public void setTargetLabel(String targetLabel) {
    this.targetLabel = targetLabel;
  }

  public String getTarget() {
    return target;
  }

  public void setTarget(String target) {
    this.target = target;
  }
}
