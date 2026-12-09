package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 讯飞语音鉴权单测。
 *
 * <p>未配置密钥时必须显式抛错（控制器据此返回 503 并给出中文提示），
 * 不能返回空地址让前端误以为可用。
 */
class UrlServiceTest {

  @Test
  @DisplayName("未配置密钥时抛 IllegalStateException")
  void rejectsWhenUnconfigured() {
    assertThatThrownBy(() -> new UrlService("", "").getUrl())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("讯飞语音未配置");
  }

  @Test
  @DisplayName("配置密钥后签发带鉴权参数的 wss 地址")
  void buildsSignedWssUrl() {
    String url = new UrlService("secret", "key").getUrl();

    assertThat(url).startsWith("wss://iat-api.xfyun.cn/v2/iat?");
    assertThat(url).contains("authorization=").contains("date=").contains("host=");
  }
}
