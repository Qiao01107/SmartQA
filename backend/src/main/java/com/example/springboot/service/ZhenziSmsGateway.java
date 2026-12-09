package com.example.springboot.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhenzi.sms.ZhenziSmsClient;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 榛子云短信通道实现。
 *
 * <p>原实现调用 {@code client.send(...)} 后直接返回成功，忽略了通道返回码：
 * 余额不足、模板不匹配、号码非法等情况都会被当成「已发送」，用户收不到短信却看到
 * 「验证码已发送」。这里解析返回 JSON，只有 {@code code=1000} 才算成功。
 */
@Component
public class ZhenziSmsGateway implements SmsGateway {

  /** 榛子云成功返回码。 */
  private static final int SUCCESS_CODE = 1000;

  private static final String DEFAULT_API_URL = "https://sms_developer.zhenzikj.com";

  private static final Logger log = LoggerFactory.getLogger(ZhenziSmsGateway.class);

  private final String apiUrl;

  private final String appId;

  private final String appSecret;

  private final String templateId;

  private final ObjectMapper objectMapper = new ObjectMapper();

  public ZhenziSmsGateway(
      @Value("${ZHENZI_SMS_URL:https://sms_developer.zhenzikj.com}") String apiUrl,
      @Value("${ZHENZI_SMS_APP_ID:}") String appId,
      @Value("${ZHENZI_SMS_APP_SECRET:}") String appSecret,
      @Value("${ZHENZI_SMS_TEMPLATE_ID:7385}") String templateId) {
    this.apiUrl = isBlank(apiUrl) ? DEFAULT_API_URL : apiUrl;
    this.appId = appId;
    this.appSecret = appSecret;
    this.templateId = templateId;
  }

  @Override
  public boolean isConfigured() {
    return !isBlank(appId) && !isBlank(appSecret);
  }

  @Override
  public boolean send(String phoneNumber, String code) {
    if (!isConfigured()) {
      return false;
    }
    try {
      ZhenziSmsClient client = new ZhenziSmsClient(apiUrl, appId, appSecret);
      Map<String, Object> params = new HashMap<>();
      params.put("number", phoneNumber);
      params.put("templateId", templateId);
      // 模板参数：验证码、有效分钟数（与模板 7385 的占位符顺序一致）。
      params.put("templateParams", new String[] {code, "5"});
      String response = client.send(params);
      JsonNode node = response == null || response.isBlank()
          ? null : objectMapper.readTree(response);
      int codeValue = node == null ? -1 : node.path("code").asInt(-1);
      if (codeValue != SUCCESS_CODE) {
        log.error("[Reset] 短信通道返回失败：code={}, message={}", codeValue,
            node == null ? "空响应" : node.path("message").asText(""));
        return false;
      }
      return true;
    } catch (Exception e) {
      log.error("[Reset] 短信发送异常：{}", e.getMessage());
      return false;
    }
  }

  private static boolean isBlank(String value) {
    return value == null || value.trim().isEmpty();
  }
}
