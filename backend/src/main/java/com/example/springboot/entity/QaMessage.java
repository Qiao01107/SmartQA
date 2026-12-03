package com.example.springboot.entity;

import java.time.LocalDateTime;

/**
 * 会话消息（M2）。一轮问答保存两条：USER（原始问题 + 改写后问题）与 ASSISTANT（回答 + 状态）。
 *
 * <p>{@code requestId} 与 {@code role} 组成会话内唯一键，用于请求幂等：
 * 同一 requestId 重复提交时，第二次不会再写入任何消息。
 */
public class QaMessage {

  /** 用户消息。 */
  public static final String ROLE_USER = "USER";

  /** 助手消息。 */
  public static final String ROLE_ASSISTANT = "ASSISTANT";

  private Long messageId;
  private String sessionId;
  private String ownerId;
  private String role;
  private int turnIndex;
  private int contextEpoch;
  private String requestId;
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
  private String answerSourceType;
  private boolean degraded;
  private Integer latencyMs;
  private LocalDateTime createdAt;

  public Long getMessageId() {
    return messageId;
  }

  public void setMessageId(Long messageId) {
    this.messageId = messageId;
  }

  public String getSessionId() {
    return sessionId;
  }

  public void setSessionId(String sessionId) {
    this.sessionId = sessionId;
  }

  public String getOwnerId() {
    return ownerId;
  }

  public void setOwnerId(String ownerId) {
    this.ownerId = ownerId;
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

  public int getContextEpoch() {
    return contextEpoch;
  }

  public void setContextEpoch(int contextEpoch) {
    this.contextEpoch = contextEpoch;
  }

  public String getRequestId() {
    return requestId;
  }

  public void setRequestId(String requestId) {
    this.requestId = requestId;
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

  public String getAnswerSourceType() {
    return answerSourceType;
  }

  public void setAnswerSourceType(String answerSourceType) {
    this.answerSourceType = answerSourceType;
  }

  public boolean isDegraded() {
    return degraded;
  }

  public void setDegraded(boolean degraded) {
    this.degraded = degraded;
  }

  public Integer getLatencyMs() {
    return latencyMs;
  }

  public void setLatencyMs(Integer latencyMs) {
    this.latencyMs = latencyMs;
  }

  public LocalDateTime getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(LocalDateTime createdAt) {
    this.createdAt = createdAt;
  }
}
