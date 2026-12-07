package com.example.springboot.dto;

import java.time.LocalDateTime;

/**
 * 会话视图（M2）：对外返回的会话信息，不含任何其他用户数据。
 */
public class QaSessionView {

  private String sessionId;
  private String status;
  private String title;
  private int turnCount;
  private int contextEpoch;
  private LocalDateTime createdAt;
  private LocalDateTime lastActiveAt;
  private LocalDateTime contextResetAt;
  private LocalDateTime closedAt;

  public String getSessionId() {
    return sessionId;
  }

  public void setSessionId(String sessionId) {
    this.sessionId = sessionId;
  }

  public String getStatus() {
    return status;
  }

  public void setStatus(String status) {
    this.status = status;
  }

  public String getTitle() {
    return title;
  }

  public void setTitle(String title) {
    this.title = title;
  }

  public int getTurnCount() {
    return turnCount;
  }

  public void setTurnCount(int turnCount) {
    this.turnCount = turnCount;
  }

  public int getContextEpoch() {
    return contextEpoch;
  }

  public void setContextEpoch(int contextEpoch) {
    this.contextEpoch = contextEpoch;
  }

  public LocalDateTime getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(LocalDateTime createdAt) {
    this.createdAt = createdAt;
  }

  public LocalDateTime getLastActiveAt() {
    return lastActiveAt;
  }

  public void setLastActiveAt(LocalDateTime lastActiveAt) {
    this.lastActiveAt = lastActiveAt;
  }

  public LocalDateTime getContextResetAt() {
    return contextResetAt;
  }

  public void setContextResetAt(LocalDateTime contextResetAt) {
    this.contextResetAt = contextResetAt;
  }

  public LocalDateTime getClosedAt() {
    return closedAt;
  }

  public void setClosedAt(LocalDateTime closedAt) {
    this.closedAt = closedAt;
  }
}
