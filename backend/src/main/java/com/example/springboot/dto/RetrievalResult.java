package com.example.springboot.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * 检索层返回的结构化结果。
 *
 * <p>它不是「答案字符串」，而是「可用答案 + 真实证据 + 每个来源的状态」，
 * 上层据此判断 DIRECT / INSUFFICIENT / ERROR，而不需要再猜答案来自哪里。
 */
public class RetrievalResult {

  /** 去重、排序并限量后的证据。 */
  private List<Evidence> evidence = new ArrayList<>();

  /** 可直接用于回答的标准答案；没有则为 null。 */
  private String directAnswer;

  /** 直接答案的来源类型：FAQ / TEMPLATE / GRAPH；没有答案时为 null。 */
  private String answerSourceType;

  /** 各来源状态。 */
  private List<RetrievalSource> sources = new ArrayList<>();

  /**
   * 本轮问题在知识图谱中解析到的实体名（未命中为 null）。
   *
   * <p>只用于「没有可用证据时」告诉用户知识库到底收录了什么，不参与答案生成：
   * 命中实体并不意味着一定有答案，答案仍然只由真实证据决定。
   */
  private String resolvedEntity;

  /**
   * 问题问的是实体的哪个「方面」（关系类型或属性名），由图谱实际存在的词表决定。
   *
   * <p>为 null 表示问题没有限定方面（例如只问了实体本身）。
   * 该值用于过滤「答非所问」的证据：问「特点」时不能拿「定义」的答案顶上。
   */
  private String askedFacet;

  /** 目标实体在图谱中实际拥有的方面（仅在没有可用证据时填充，用于兜底说明）。 */
  private List<String> availableFacets = new ArrayList<>();

  /** 由图谱内容动态生成的示例问题（仅在没有可用证据时填充）。 */
  private List<String> examples = new ArrayList<>();

  public boolean hasDirectAnswer() {
    return directAnswer != null && !directAnswer.isBlank();
  }

  /** 是否有任一来源查询失败（EMPTY 不算失败）。 */
  public boolean isAnySourceFailed() {
    return sources.stream().anyMatch(RetrievalSource::isFailed);
  }

  /** 失败来源的类型清单，用于安全地写进响应说明。 */
  public List<String> failedSourceTypes() {
    return sources.stream()
        .filter(RetrievalSource::isFailed)
        .map(RetrievalSource::getSourceType)
        .toList();
  }

  public List<Evidence> getEvidence() {
    return evidence;
  }

  public void setEvidence(List<Evidence> evidence) {
    this.evidence = evidence == null ? new ArrayList<>() : evidence;
  }

  public String getDirectAnswer() {
    return directAnswer;
  }

  public void setDirectAnswer(String directAnswer) {
    this.directAnswer = directAnswer;
  }

  public String getAnswerSourceType() {
    return answerSourceType;
  }

  public void setAnswerSourceType(String answerSourceType) {
    this.answerSourceType = answerSourceType;
  }

  public List<RetrievalSource> getSources() {
    return sources;
  }

  public void setSources(List<RetrievalSource> sources) {
    this.sources = sources == null ? new ArrayList<>() : sources;
  }

  public String getResolvedEntity() {
    return resolvedEntity;
  }

  public void setResolvedEntity(String resolvedEntity) {
    this.resolvedEntity = resolvedEntity;
  }

  public String getAskedFacet() {
    return askedFacet;
  }

  public void setAskedFacet(String askedFacet) {
    this.askedFacet = askedFacet;
  }

  public List<String> getAvailableFacets() {
    return availableFacets;
  }

  public void setAvailableFacets(List<String> availableFacets) {
    this.availableFacets = availableFacets == null ? new ArrayList<>() : availableFacets;
  }

  public List<String> getExampleQuestions() {
    return examples;
  }

  public void setExampleQuestions(List<String> examples) {
    this.examples = examples == null ? new ArrayList<>() : examples;
  }
}
