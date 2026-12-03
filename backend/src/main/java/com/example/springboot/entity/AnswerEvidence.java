package com.example.springboot.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 回答证据绑定（M2）：把本轮回答真正引用的证据落到库里，便于事后核对。
 *
 * <p>只保存证据摘要（{@code contentSnippet} 截断到 500 字），不保存整段知识或完整对话。
 */
public class AnswerEvidence {

  private Long id;
  private Long messageId;
  private String evidenceId;
  private String sourceType;
  private String sourceId;
  private String contentSnippet;
  private BigDecimal score;
  private String retrievalMethod;
  private String sourceSnapshot;
  private LocalDateTime createdAt;

  public Long getId() {
    return id;
  }

  public void setId(Long id) {
    this.id = id;
  }

  public Long getMessageId() {
    return messageId;
  }

  public void setMessageId(Long messageId) {
    this.messageId = messageId;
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

  public String getContentSnippet() {
    return contentSnippet;
  }

  public void setContentSnippet(String contentSnippet) {
    this.contentSnippet = contentSnippet;
  }

  public BigDecimal getScore() {
    return score;
  }

  public void setScore(BigDecimal score) {
    this.score = score;
  }

  public String getRetrievalMethod() {
    return retrievalMethod;
  }

  public void setRetrievalMethod(String retrievalMethod) {
    this.retrievalMethod = retrievalMethod;
  }

  public String getSourceSnapshot() {
    return sourceSnapshot;
  }

  public void setSourceSnapshot(String sourceSnapshot) {
    this.sourceSnapshot = sourceSnapshot;
  }

  public LocalDateTime getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(LocalDateTime createdAt) {
    this.createdAt = createdAt;
  }
}
