package com.example.springboot.model;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 模型适配层配置（全部来自部署环境，仓库内不出现真实密钥）。
 *
 * <p>默认值刻意「什么都不接」：{@code enabled=false}、{@code adapter=disabled}，
 * 既不填模型名称也不填 API 地址——本阶段未确定具体协议，填任何产品名或 URL 都是虚构配置。
 *
 * <p>安全约束：
 * <ul>
 *   <li>{@code apiKey} 只从后端环境变量读取，不写数据库、不返回前端、不进日志；</li>
 *   <li>{@link #toString()} 只输出「是否已配置」，不输出密钥内容；</li>
 *   <li>超时与重试参数做上下界收敛，避免配置错误导致请求悬挂或重试风暴。</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "llm")
public class ModelProperties {

  /** 是否启用模型生成；默认 false，关闭时系统仍可用本地知识库正常回答。 */
  private boolean enabled = false;

  /** 适配器类型：disabled / mock / aliyun（真实供应商适配器，需同时提供地址、模型、凭据）。 */
  private String adapter = "disabled";

  /**
   * 真实供应商调用协议：当前仅 {@code openai-compatible}（阿里云百炼兼容模式）有实现。
   *
   * <p>把协议做成配置项、而不是在代码里假定一种格式，是因为协议本身尚未与真实账号联调确认；
   * 取值无法识别或选择了未实现的协议时，装配层会 fail-closed 到 disabled，不会「将就着发请求」。
   */
  private String protocol = "openai-compatible";

  /** 服务地址：仅真实适配器使用，默认留空（不填虚构地址）。 */
  private String baseUrl = "";

  /** 模型名称：仅真实适配器使用，默认留空（不填虚构产品名）。 */
  private String model = "";

  /** 凭据：仅允许由环境变量注入，禁止落库、禁止回显。 */
  private String apiKey = "";

  /** 建连超时（毫秒）。 */
  private int connectTimeoutMs = 3000;

  /** 读取超时（毫秒）。 */
  private int readTimeoutMs = 15000;

  /** 单次问答内模型调用的总预算（毫秒），包含重试与等待。 */
  private int callBudgetMs = 20000;

  /** 暂时故障的最大重试次数（401/403 与坏参数不重试）。 */
  private int maxRetries = 1;

  /** 是否显式选择了 Mock 适配器。 */
  public boolean isMockAdapter() {
    return "mock".equalsIgnoreCase(adapter == null ? "" : adapter.trim());
  }

  /** 是否显式选择了阿里云真实适配器。 */
  public boolean isAliyunAdapter() {
    return "aliyun".equalsIgnoreCase(adapter == null ? "" : adapter.trim());
  }

  /** 真实适配器是否具备最小可用配置（地址 + 模型 + 凭据），缺任意一项都不允许发起真实请求。 */
  public boolean isRealAdapterReady() {
    return !isBlank(baseUrl) && !isBlank(model) && hasApiKey();
  }

  /** 缺失的配置项名称（用于告警文案，不含任何配置值）。 */
  public String missingRealAdapterFields() {
    StringBuilder builder = new StringBuilder();
    if (isBlank(baseUrl)) {
      builder.append("LLM_BASE_URL ");
    }
    if (isBlank(model)) {
      builder.append("LLM_MODEL ");
    }
    if (!hasApiKey()) {
      builder.append("LLM_API_KEY ");
    }
    return builder.toString().trim();
  }

  private static boolean isBlank(String value) {
    return value == null || value.trim().isEmpty();
  }

  /** 交给 ModelRequest 的调用预算（毫秒），已做上下界收敛。 */
  public long effectiveTimeoutMs() {
    return Math.min(callBudgetMs, readTimeoutMs);
  }

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public String getAdapter() {
    return adapter;
  }

  public void setAdapter(String adapter) {
    this.adapter = adapter == null || adapter.trim().isEmpty() ? "disabled" : adapter.trim();
  }

  public String getProtocol() {
    return protocol;
  }

  public void setProtocol(String protocol) {
    this.protocol = protocol == null || protocol.trim().isEmpty()
        ? "openai-compatible" : protocol.trim();
  }

  public String getBaseUrl() {
    return baseUrl;
  }

  public void setBaseUrl(String baseUrl) {
    this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
  }

  public String getModel() {
    return model;
  }

  public void setModel(String model) {
    this.model = model == null ? "" : model.trim();
  }

  public String getApiKey() {
    return apiKey;
  }

  public void setApiKey(String apiKey) {
    this.apiKey = apiKey == null ? "" : apiKey.trim();
  }

  public int getConnectTimeoutMs() {
    return connectTimeoutMs;
  }

  public void setConnectTimeoutMs(int connectTimeoutMs) {
    this.connectTimeoutMs = clamp(connectTimeoutMs, 500, 10_000, 3000);
  }

  public int getReadTimeoutMs() {
    return readTimeoutMs;
  }

  public void setReadTimeoutMs(int readTimeoutMs) {
    this.readTimeoutMs = clamp(readTimeoutMs, 1000, 60_000, 15000);
  }

  public int getCallBudgetMs() {
    return callBudgetMs;
  }

  public void setCallBudgetMs(int callBudgetMs) {
    this.callBudgetMs = clamp(callBudgetMs, 1000, 120_000, 20000);
  }

  public int getMaxRetries() {
    return maxRetries;
  }

  public void setMaxRetries(int maxRetries) {
    this.maxRetries = clamp(maxRetries, 0, 3, 1);
  }

  /** 是否已配置凭据（只回答有/无，不暴露内容）。 */
  public boolean hasApiKey() {
    return apiKey != null && !apiKey.isBlank();
  }

  private static int clamp(int value, int min, int max, int fallback) {
    if (value <= 0) {
      return fallback;
    }
    return Math.max(min, Math.min(max, value));
  }

  /** 只输出非敏感状态，避免密钥被日志或异常信息带出。 */
  @Override
  public String toString() {
    return "ModelProperties{enabled=" + enabled + ", adapter=" + adapter
        + ", protocol=" + protocol
        + ", model=" + (model == null || model.isBlank() ? "<unset>" : model)
        + ", baseUrl=" + (baseUrl == null || baseUrl.isBlank() ? "<unset>" : "<configured>")
        + ", apiKey=" + (hasApiKey() ? "<configured>" : "<unset>")
        + ", connectTimeoutMs=" + connectTimeoutMs
        + ", readTimeoutMs=" + readTimeoutMs
        + ", callBudgetMs=" + callBudgetMs
        + ", maxRetries=" + maxRetries + '}';
  }
}
