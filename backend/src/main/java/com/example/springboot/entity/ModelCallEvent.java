package com.example.springboot.entity;

import java.time.LocalDateTime;

/**
 * 模型调用脱敏事件（M4）。
 *
 * <p>刻意不包含：API Key、JWT、提示词全文、用户问题全文、模型回答全文。
 * 只保留排障所需的状态、耗时、失败分类、重试次数与降级标记。
 */
public class ModelCallEvent {

  private Long eventId;
  private String requestId;
  private String sessionId;
  private String provider;
  private String modelMode;
  private String status;
  private String errorType;
  private Integer upstreamStatus;
  private Integer latencyMs;
  private int retryCount;
  private boolean fallbackUsed;
  private String degradedSources;
  private LocalDateTime createdAt;

  public Long getEventId() {
    return eventId;
  }

  public void setEventId(Long eventId) {
    this.eventId = eventId;
  }

  public String getRequestId() {
    return requestId;
  }

  public void setRequestId(String requestId) {
    this.requestId = requestId;
  }

  public String getSessionId() {
    return sessionId;
  }

  public void setSessionId(String sessionId) {
    this.sessionId = sessionId;
  }

  public String getProvider() {
    return provider;
  }

  public void setProvider(String provider) {
    this.provider = provider;
  }

  public String getModelMode() {
    return modelMode;
  }

  public void setModelMode(String modelMode) {
    this.modelMode = modelMode;
  }

  public String getStatus() {
    return status;
  }

  public void setStatus(String status) {
    this.status = status;
  }

  public String getErrorType() {
    return errorType;
  }

  public void setErrorType(String errorType) {
    this.errorType = errorType;
  }

  public Integer getUpstreamStatus() {
    return upstreamStatus;
  }

  public void setUpstreamStatus(Integer upstreamStatus) {
    this.upstreamStatus = upstreamStatus;
  }

  public Integer getLatencyMs() {
    return latencyMs;
  }

  public void setLatencyMs(Integer latencyMs) {
    this.latencyMs = latencyMs;
  }

  public int getRetryCount() {
    return retryCount;
  }

  public void setRetryCount(int retryCount) {
    this.retryCount = retryCount;
  }

  public boolean isFallbackUsed() {
    return fallbackUsed;
  }

  public void setFallbackUsed(boolean fallbackUsed) {
    this.fallbackUsed = fallbackUsed;
  }

  public String getDegradedSources() {
    return degradedSources;
  }

  public void setDegradedSources(String degradedSources) {
    this.degradedSources = degradedSources;
  }

  public LocalDateTime getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(LocalDateTime createdAt) {
    this.createdAt = createdAt;
  }
}
