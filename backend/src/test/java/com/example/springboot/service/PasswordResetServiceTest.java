package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.springboot.entity.WebUsers;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 找回密码流程单测。
 *
 * <p>重点验证：短信未配置时 fail-closed（不签发验证码、不调用通道）、通道返回失败时
 * 不当成「已发送」、验证码一次性、错误次数上限与发送频率限制。
 */
class PasswordResetServiceTest {

  private static final String ACCOUNT = "admin";

  private static final String PHONE = "13800000000";

  private static final String NEW_PASSWORD = "abcd1234";

  private final WebLoginService webLoginService = mock(WebLoginService.class);

  private PasswordResetService service(SmsGateway gateway) {
    WebUsers user = new WebUsers();
    user.setAccount(ACCOUNT);
    user.setPhone(PHONE);
    when(webLoginService.findByAccount(ACCOUNT)).thenReturn(user);
    when(webLoginService.changePassword(anyString(), anyString())).thenReturn(true);
    return new PasswordResetService(webLoginService, gateway);
  }

  @Test
  @DisplayName("短信未配置：拒绝签发验证码且不调用通道")
  void failClosedWhenSmsUnconfigured() {
    FakeSmsGateway gateway = new FakeSmsGateway(false, true);
    PasswordResetService service = service(gateway);

    Map<String, Object> body = service.requestCode(ACCOUNT, PHONE);

    assertThat(body.get("success")).isEqualTo(false);
    assertThat(String.valueOf(body.get("message"))).contains("短信服务未配置");
    assertThat(gateway.sendCount).isZero();
    // 没有签发验证码：任意验证码都应立即被判为过期。
    assertThat(String.valueOf(service.resetPassword(ACCOUNT, PHONE, "123456", NEW_PASSWORD)
        .get("message"))).contains("验证码已过期");
  }

  @Test
  @DisplayName("账号与手机号不匹配时统一提示，避免枚举账号")
  void rejectsMismatchedPhone() {
    PasswordResetService service = service(new FakeSmsGateway(true, true));

    Map<String, Object> body = service.requestCode(ACCOUNT, "13900000000");

    assertThat(body.get("success")).isEqualTo(false);
    assertThat(body.get("message")).isEqualTo("账号与手机号不匹配");
  }

  @Test
  @DisplayName("通道返回失败时不签发验证码")
  void doesNotIssueCodeWhenGatewayFails() {
    FakeSmsGateway gateway = new FakeSmsGateway(true, false);
    PasswordResetService service = service(gateway);

    Map<String, Object> body = service.requestCode(ACCOUNT, PHONE);

    assertThat(body.get("success")).isEqualTo(false);
    assertThat(String.valueOf(body.get("message"))).contains("发送失败");
    assertThat(gateway.sendCount).isEqualTo(1);
    assertThat(String.valueOf(service.resetPassword(ACCOUNT, PHONE, "123456", NEW_PASSWORD)
        .get("message"))).contains("验证码已过期");
  }

  @Test
  @DisplayName("验证码正确即重置成功，且同码不能复用")
  void resetsOnceWithValidCode() {
    FakeSmsGateway gateway = new FakeSmsGateway(true, true);
    PasswordResetService service = service(gateway);

    assertThat(service.requestCode(ACCOUNT, PHONE).get("success")).isEqualTo(true);
    assertThat(gateway.lastCode).hasSize(6);

    Map<String, Object> reset = service.resetPassword(ACCOUNT, PHONE, gateway.lastCode, NEW_PASSWORD);
    assertThat(reset.get("success")).isEqualTo(true);
    verify(webLoginService).changePassword(ACCOUNT, NEW_PASSWORD);

    assertThat(String.valueOf(service.resetPassword(ACCOUNT, PHONE, gateway.lastCode, NEW_PASSWORD)
        .get("message"))).contains("验证码已过期");
  }

  @Test
  @DisplayName("60 秒内重复申请被限流，只发一条短信")
  void rateLimitedWithinOneMinute() {
    FakeSmsGateway gateway = new FakeSmsGateway(true, true);
    PasswordResetService service = service(gateway);

    assertThat(service.requestCode(ACCOUNT, PHONE).get("success")).isEqualTo(true);

    Map<String, Object> second = service.requestCode(ACCOUNT, PHONE);
    assertThat(second.get("success")).isEqualTo(false);
    assertThat(String.valueOf(second.get("message"))).contains("过于频繁");
    assertThat(gateway.sendCount).isEqualTo(1);
  }

  @Test
  @DisplayName("验证码错误累计到上限后作废")
  void invalidatesAfterTooManyWrongCodes() {
    FakeSmsGateway gateway = new FakeSmsGateway(true, true);
    PasswordResetService service = service(gateway);
    service.requestCode(ACCOUNT, PHONE);
    String wrong = "123456".equals(gateway.lastCode) ? "654321" : "123456";

    for (int i = 0; i < 5; i++) {
      assertThat(String.valueOf(service.resetPassword(ACCOUNT, PHONE, wrong, NEW_PASSWORD)
          .get("message"))).contains("验证码错误");
    }
    assertThat(String.valueOf(service.resetPassword(ACCOUNT, PHONE, wrong, NEW_PASSWORD)
        .get("message"))).contains("错误次数过多");
  }

  /** 短信通道替身：可配置成功/失败与是否已配置，并记录最后一次验证码。 */
  private static final class FakeSmsGateway implements SmsGateway {

    private final boolean configured;

    private final boolean sendResult;

    private int sendCount;

    private String lastCode;

    private FakeSmsGateway(boolean configured, boolean sendResult) {
      this.configured = configured;
      this.sendResult = sendResult;
    }

    @Override
    public boolean isConfigured() {
      return configured;
    }

    @Override
    public boolean send(String phoneNumber, String code) {
      sendCount++;
      lastCode = code;
      return sendResult;
    }
  }
}
