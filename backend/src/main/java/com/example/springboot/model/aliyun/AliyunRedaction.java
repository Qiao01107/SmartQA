package com.example.springboot.model.aliyun;

import java.util.regex.Pattern;

/**
 * 脱敏工具：确保 API Key、Bearer 令牌、疑似长密钥串不会出现在日志、异常信息或审计摘要里。
 *
 * <p>调用真实上游时，最容易被顺手带出的不是请求体，而是：
 * <ul>
 *   <li>错误信息里拼进去的 {@code Authorization} 头（{@code Bearer sk-xxx}）；</li>
 *   <li>上游返回体里回显的密钥（部分网关会把 key 前缀写进 message）；</li>
 *   <li>异常 toString 里带的 URL query（若有人把 key 放进 query）。</li>
 * </ul>
 *
 * <p>本类被适配器的<b>所有</b>对外字符串（{@code errorMessage}、日志参数、{@code toString}）
 * 统一过一遍，因此测试可以直接断言「输出里没有 key」。
 */
public final class AliyunRedaction {

  /** 阿里云 DashScope 的 key 形态：sk- 开头，后接较长的字母数字串。 */
  private static final Pattern SK_KEY = Pattern.compile("sk-[A-Za-z0-9_\\-]{8,}");

  /** Authorization 头整体。 */
  private static final Pattern BEARER = Pattern.compile("(?i)bearer\\s+[A-Za-z0-9._\\-]+");

  /** 常见通用密钥字段（api_key、apiKey、access_token...）。 */
  private static final Pattern KEY_FIELD = Pattern.compile(
      "(?i)(api[_-]?key|access[_-]?token|secret)(\\s*[=:]\\s*)([A-Za-z0-9._\\-]{8,})");

  /** 脱敏后的固定占位符。 */
  public static final String MASK = "***";

  private AliyunRedaction() {
  }

  /**
   * 对文本做多轮脱敏。
   *
   * @param text 原始文本，可为 null
   * @return 脱敏后的文本；null 输入返回 null
   */
  public static String redact(String text) {
    if (text == null || text.isEmpty()) {
      return text;
    }
    String result = BEARER.matcher(text).replaceAll("Bearer " + MASK);
    result = SK_KEY.matcher(result).replaceAll(MASK);
    result = KEY_FIELD.matcher(result).replaceAll("$1$2" + MASK);
    return result;
  }

  /**
   * 截断 + 脱敏：用于「上游返回体摘要」这类既怕长又怕泄密的场景。
   *
   * @param text      原始文本
   * @param maxLength 最大保留长度
   * @return 安全的短摘要
   */
  public static String summarize(String text, int maxLength) {
    if (text == null) {
      return "";
    }
    String redacted = redact(text).replaceAll("\\s+", " ").trim();
    if (redacted.length() <= maxLength) {
      return redacted;
    }
    return redacted.substring(0, Math.max(0, maxLength)) + "…";
  }
}
