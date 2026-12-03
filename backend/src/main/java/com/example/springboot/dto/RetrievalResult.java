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
}
