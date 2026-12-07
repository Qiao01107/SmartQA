package com.example.springboot.dto;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 会话消息视图（M2）。
 *
 * <p>USER 行带原始问题与改写后问题，ASSISTANT 行带回答与绑定证据；
 * 历史查询据此可以完整还原「当时问了什么、改写成什么、依据了哪些证据」。
 */
public class QaMessageView {

  private Long messageId;
  private String role;
  private int turnIndex;
  private String originalQuestion;
  private String resolvedQuestion;
  private boolean rewriteApplied;
  private String rewriteReason;
  private String answer;
  private String answerMode;
  private String resultType;
  private String status;
  private String errorCode;
  private String modelMode;
  private boolean degraded;
  private LocalDateTime createdAt;
  private List<Evidence> evidence = new ArrayList<>();

  public Long getMessageId() {
    return messageId;
  }

  public void setMessageId(Long messageId) {
    this.messageId = messageId;
  }

  public String getRole() {
    return role;
  }

  public void setRole(String role) {
    this.role = role;
  }

  public int getTurnIndex() {
    return turnIndex;
  }

  public void setTurnIndex(int turnIndex) {
    this.turnIndex = turnIndex;
  }

  public String getOriginalQuestion() {
    return originalQuestion;
  }

  public void setOriginalQuestion(String originalQuestion) {
    this.originalQuestion = originalQuestion;
  }

  public String getResolvedQuestion() {
    return resolvedQuestion;
  }

  public void setResolvedQuestion(String resolvedQuestion) {
    this.resolvedQuestion = resolvedQuestion;
  }

  public boolean isRewriteApplied() {
    return rewriteApplied;
  }

  public void setRewriteApplied(boolean rewriteApplied) {
    this.rewriteApplied = rewriteApplied;
  }

  public String getRewriteReason() {
    return rewriteReason;
  }

  public void setRewriteReason(String rewriteReason) {
    this.rewriteReason = rewriteReason;
  }

  public String getAnswer() {
    return answer;
  }

  public void setAnswer(String answer) {
    this.answer = answer;
  }

  public String getAnswerMode() {
    return answerMode;
  }

  public void setAnswerMode(String answerMode) {
    this.answerMode = answerMode;
  }

  public String getResultType() {
    return resultType;
  }

  public void setResultType(String resultType) {
    this.resultType = resultType;
  }

  public String getStatus() {
    return status;
  }

  public void setStatus(String status) {
    this.status = status;
  }

  public String getErrorCode() {
    return errorCode;
  }

  public void setErrorCode(String errorCode) {
    this.errorCode = errorCode;
  }

  public String getModelMode() {
    return modelMode;
  }

  public void setModelMode(String modelMode) {
    this.modelMode = modelMode;
  }

  public boolean isDegraded() {
    return degraded;
  }

  public void setDegraded(boolean degraded) {
    this.degraded = degraded;
  }

  public LocalDateTime getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(LocalDateTime createdAt) {
    this.createdAt = createdAt;
  }

  public List<Evidence> getEvidence() {
    return evidence;
  }

  public void setEvidence(List<Evidence> evidence) {
    this.evidence = evidence == null ? new ArrayList<>() : evidence;
  }
}
