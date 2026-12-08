package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 限流与登录失败锁定的单元测试。 */
class RateLimitServiceTest {

  @Test
  @DisplayName("固定窗口：超过上限后拒绝，窗口内剩余请求继续放行")
  void limitsWithinWindow() {
    RateLimitService service = new RateLimitService(2, 5, 15);

    assertThat(service.allow("qa:u1", 2, 60_000)).isTrue();
    assertThat(service.allow("qa:u1", 2, 60_000)).isTrue();
    assertThat(service.allow("qa:u1", 2, 60_000)).isFalse();
    // 不同 key 互不影响。
    assertThat(service.allow("qa:u2", 2, 60_000)).isTrue();
    assertThat(service.retryAfterSeconds("qa:u1", 60_000)).isGreaterThanOrEqualTo(1);
  }

  @Test
  @DisplayName("登录连续失败达到阈值后锁定，成功后清除计数")
  void locksAfterRepeatedFailures() {
    RateLimitService service = new RateLimitService(30, 2, 15);

    service.onLoginFailure("login:13800000000");
    assertThat(service.isLoginLocked("login:13800000000")).isFalse();

    service.onLoginFailure("login:13800000000");
    assertThat(service.isLoginLocked("login:13800000000")).isTrue();
    assertThat(service.loginLockRemainingSeconds("login:13800000000")).isPositive();

    service.onLoginSuccess("login:13800000000");
    assertThat(service.isLoginLocked("login:13800000000")).isFalse();
  }
}
