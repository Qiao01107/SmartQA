package com.example.springboot.dto;

/**
 * 统一问答请求。
 *
 * <p>身份不由本对象决定：{@code userId} 只是客户端可能携带的<b>声明值</b>，
 * 服务端只把它与 JWT 中的真实身份做一致性校验，绝不用它查询或写入数据。
 *
 * <p>本阶段不接入会话管理，因此不接收 conversationId / sessionId；
 * 客户端多传的字段会被 Jackson 忽略，不会被误当成已支持的会话能力。
 */
public class QaRequest {

  /** 用户问题（必填）。 */
  private String question;

  /** 本轮请求标识，客户端生成；为空时由服务端生成以保证响应可关联。 */
  private String requestId;

  /** 是否来自语音输入（仅作来源标记，不影响检索逻辑）。 */
  private Boolean isVoice;

  /** 客户端自声明的用户标识，仅用于与令牌身份比对。 */
  private String userId;

  /**
   * 会话 ID（M2，可选）。
   *
   * <p>为空时保持单轮无状态行为（与第二阶段完全一致）；
   * 非空时必须属于当前登录用户，否则 403/404。
   */
  private String sessionId;

  public QaRequest() {
  }

  public QaRequest(String question, String requestId, Boolean isVoice, String userId) {
    this.question = question;
    this.requestId = requestId;
    this.isVoice = isVoice;
    this.userId = userId;
  }

  public String getQuestion() {
    return question;
  }

  public void setQuestion(String question) {
    this.question = question;
  }

  public String getRequestId() {
    return requestId;
  }

  public void setRequestId(String requestId) {
    this.requestId = requestId;
  }

  public Boolean getIsVoice() {
    return isVoice;
  }

  public void setIsVoice(Boolean isVoice) {
    this.isVoice = isVoice;
  }

  public String getUserId() {
    return userId;
  }

  public void setUserId(String userId) {
    this.userId = userId;
  }

  public String getSessionId() {
    return sessionId;
  }

  public void setSessionId(String sessionId) {
    this.sessionId = sessionId;
  }
}
