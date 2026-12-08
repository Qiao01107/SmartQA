package com.example.springboot.dto;

import com.example.springboot.entity.QaSession;
import java.time.LocalDateTime;

/**
 * 会话视图（M2）：对外返回的会话信息，不含任何其他用户数据。
 */
public class QaSessionView {

  /** 实体 → 视图的唯一转换入口，避免控制器与服务层各写一份、日后漂移。 */
  public static QaSessionView of(QaSession session) {
    if (session == null) {
      return null;
    }
    QaSessionView view = new QaSessionView();
    view.setSessionId(session.getSessionId());
    view.setStatus(session.getStatus());
    view.setTitle(session.getTitle());
    view.setTurnCount(session.getTurnCount());
    view.setContextEpoch(session.getContextEpoch());
    view.setCreatedAt(session.getCreatedAt());
    view.setLastActiveAt(session.getLastActiveAt());
    view.setContextResetAt(session.getContextResetAt());
    view.setClosedAt(session.getClosedAt());
    return view;
  }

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
