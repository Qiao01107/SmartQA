package com.example.springboot.service;

/**
 * 短信通道抽象。
 *
 * <p>找回密码流程只依赖本接口：真实实现是 {@link ZhenziSmsGateway}（榛子云），
 * 测试可注入替身。未配置凭据时 {@link #isConfigured()} 返回 {@code false}，
 * 调用方据此直接拒绝签发验证码（fail-closed），避免把「页面上有按钮」当成短信可用。
 */
public interface SmsGateway {

  /** 是否已配置可用凭据。未配置时调用方必须直接拒绝发信。 */
  boolean isConfigured();

  /**
   * 发送验证码短信。
   *
   * @return 仅当通道明确返回成功时为 {@code true}；异常、非成功返回码、空响应一律视为失败
   */
  boolean send(String phoneNumber, String code);
}
