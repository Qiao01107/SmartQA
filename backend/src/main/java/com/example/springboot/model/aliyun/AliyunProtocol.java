package com.example.springboot.model.aliyun;

/**
 * 阿里云百炼（DashScope）调用协议的**配置化**取值。
 *
 * <p>为什么要把协议做成枚举而不是直接写死一种格式：任务书明确要求「协议选择采用配置化方式，
 * 不要在未确认协议的情况下假定阿里云接口格式」。因此代码只承认<b>显式声明</b>的协议，
 * 未声明或声明了尚未实现的协议时一律<b>拒绝装配</b>（fail-closed），
 * 绝不猜测请求体、猜测路径或猜测响应字段。
 *
 * <p>当前实现状态：
 * <ul>
 *   <li>{@link #OPENAI_COMPATIBLE}：<b>已实现</b>。走百炼的 OpenAI 兼容模式
 *       （{@code https://dashscope.aliyuncs.com/compatible-mode/v1}），
 *       请求体为 {@code {model, messages[], stream:false}}，响应取 {@code choices[0].message.content}；</li>
 *   <li>{@link #DASHSCOPE_NATIVE}：<b>未实现</b>。原生的 {@code /api/v1/services/aigc/text-generation/generation}
 *       协议未在本阶段确认，因此只登记取值、不提供实现；选了它会在装配阶段被拒绝并提示。</li>
 * </ul>
 */
public enum AliyunProtocol {

  /** OpenAI 兼容模式（百炼提供），本阶段唯一被实现的协议。 */
  OPENAI_COMPATIBLE("openai-compatible", true),

  /** 百炼原生协议，本阶段未确认、未实现。 */
  DASHSCOPE_NATIVE("dashscope-native", false);

  /** 配置文件中使用的取值。 */
  private final String configValue;

  /** 是否已有可用实现。 */
  private final boolean implemented;

  AliyunProtocol(String configValue, boolean implemented) {
    this.configValue = configValue;
    this.implemented = implemented;
  }

  public String configValue() {
    return configValue;
  }

  public boolean isImplemented() {
    return implemented;
  }

  /**
   * 解析配置取值。
   *
   * @param raw 配置值，允许 null / 空（视为 {@link #OPENAI_COMPATIBLE}，因为这是唯一已实现的协议）
   * @param defaultProtocol 缺省协议
   * @return 匹配到的协议；取值无法识别时返回 null（由调用方 fail-closed 处理）
   */
  public static AliyunProtocol resolve(String raw, AliyunProtocol defaultProtocol) {
    if (raw == null || raw.trim().isEmpty()) {
      return defaultProtocol;
    }
    String normalized = raw.trim().toLowerCase().replace('_', '-');
    for (AliyunProtocol protocol : values()) {
      if (protocol.configValue.equals(normalized) || protocol.name().equalsIgnoreCase(normalized)) {
        return protocol;
      }
    }
    return null;
  }

  /** 所有已实现的协议取值，供部署文档与错误提示使用。 */
  public static String implementedValues() {
    StringBuilder builder = new StringBuilder();
    for (AliyunProtocol protocol : values()) {
      if (!protocol.implemented) {
        continue;
      }
      if (builder.length() > 0) {
        builder.append(" / ");
      }
      builder.append(protocol.configValue);
    }
    return builder.toString();
  }
}
