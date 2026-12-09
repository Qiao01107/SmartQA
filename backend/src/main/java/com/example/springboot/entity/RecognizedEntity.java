package com.example.springboot.entity;

/**
 * 图谱实体识别结果（M3 知识图谱可解释问答的第一步）。
 *
 * <p>表示从用户问句中命中的一个知识图谱实体：{@code id} 与 MySQL {@code entity}
 * 表主键、Neo4j 节点 {@code bid} 一致；{@code matchedText} 是问句中实际命中的实体名。
 *
 * <p>注意：这是本地识别结果的内部结构，对外 Evidence 字段格式后续需与 RAG 模块统一，
 * 届时只在返回层做映射，不改动本类的识别逻辑。
 */
public class RecognizedEntity {

  /** 业务实体 id（对应 entity 表主键 / Neo4j 节点 bid）。 */
  private int id;

  /** 实体标签（节点类型）。 */
  private String label;

  /** 实体名称。 */
  private String name;

  /** 问句中命中的实体名（当前版本与 name 一致，预留别名扩展）。 */
  private String matchedText;

  public RecognizedEntity() {
  }

  public RecognizedEntity(int id, String label, String name, String matchedText) {
    this.id = id;
    this.label = label;
    this.name = name;
    this.matchedText = matchedText;
  }

  public int getId() {
    return id;
  }

  public void setId(int id) {
    this.id = id;
  }

  public String getLabel() {
    return label;
  }

  public void setLabel(String label) {
    this.label = label;
  }

  public String getName() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public String getMatchedText() {
    return matchedText;
  }

  public void setMatchedText(String matchedText) {
    this.matchedText = matchedText;
  }
}
