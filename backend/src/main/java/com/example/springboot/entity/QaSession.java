package com.example.springboot.entity;

import java.time.LocalDateTime;

/**
 * 多轮问答会话（M2）。
 *
 * <p>{@code ownerId} 只来自 JWT 身份，绝不取自请求体；{@code contextEpoch} 用于隔离
 * 「上下文重置」前后的历史：重置只 +1，不删除任何 {@code qa_message} 记录。
 */
public class QaSession {

  /** 会话状态：活跃。 */
  public static final String STATUS_ACTIVE = "ACTIVE";

  /** 会话状态：已关闭。 */
  public static final String STATUS_CLOSED = "CLOSED";

  private String sessionId;
  private String ownerId;
  private String status;
  private String title;
  private int turnCount;
  private int contextEpoch;
  private LocalDateTime contextResetAt;
  private LocalDateTime createdAt;
  private LocalDateTime updatedAt;
  private LocalDateTime lastActiveAt;
  private LocalDateTime closedAt;
  private int version;

  public boolean isActive() {
    return STATUS_ACTIVE.equals(status);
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

  public LocalDateTime getContextResetAt() {
    return contextResetAt;
  }

  public void setContextResetAt(LocalDateTime contextResetAt) {
    this.contextResetAt = contextResetAt;
  }

  public LocalDateTime getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(LocalDateTime createdAt) {
    this.createdAt = createdAt;
  }

  public LocalDateTime getUpdatedAt() {
    return updatedAt;
  }

  public void setUpdatedAt(LocalDateTime updatedAt) {
    this.updatedAt = updatedAt;
  }

  public LocalDateTime getLastActiveAt() {
    return lastActiveAt;
  }

  public void setLastActiveAt(LocalDateTime lastActiveAt) {
    this.lastActiveAt = lastActiveAt;
  }

  public LocalDateTime getClosedAt() {
    return closedAt;
  }

  public void setClosedAt(LocalDateTime closedAt) {
    this.closedAt = closedAt;
  }

  public int getVersion() {
    return version;
  }

  public void setVersion(int version) {
    this.version = version;
  }
}
