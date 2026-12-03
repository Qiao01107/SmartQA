package com.example.springboot.model;

import com.example.springboot.model.aliyun.AliyunDashScopeModelClient;
import com.example.springboot.model.aliyun.AliyunProtocol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 模型适配层装配。
 *
 * <p>装配规则（刻意保守，避免「悄悄用 Mock 冒充真实模型」）：
 * <ol>
 *   <li>{@code llm.enabled=false}（默认）→ {@link DisabledModelClient}，不加载任何 Mock；</li>
 *   <li>{@code llm.enabled=true} 且 {@code llm.adapter=mock} → {@link MockModelClient}，
 *       所有结果标 {@code modelMode=MOCK}；</li>
 *   <li>{@code llm.enabled=true} 且 {@code llm.adapter=aliyun} → 真实适配器
 *       {@link AliyunDashScopeModelClient}，但<b>必须同时满足</b>：协议已实现、
 *       {@code LLM_BASE_URL} / {@code LLM_MODEL} / {@code LLM_API_KEY} 三项均已配置。
 *       缺任意一项都<b>不会</b>发起真实请求，而是装配 {@link DisabledModelClient} 并告警；</li>
 *   <li>其它 adapter 取值 → 装配 {@link DisabledModelClient} 并告警，<b>不</b>静默切换到 Mock。</li>
 * </ol>
 *
 * <p>关键取舍：真实适配器「配置不全」时选择 disabled 而不是 mock，是因为用户明确要求「没有凭据时
 * 不发起真实网络请求、不虚构调用结果、不启用 REAL 模式」。disabled 会让编排层如实返回
 * {@code LLM_DISABLED}，这比给出一个看起来正常的 Mock 答案更诚实。
 *
 * <p>普通运行永远拿不到 Mock，除非显式把 adapter 改成 mock；这一点由单测
 * {@code ModelConfigurationTest} 固化，防止后续误改。
 */
@Configuration
@EnableConfigurationProperties(ModelProperties.class)
public class ModelConfiguration {

  private static final Logger log = LoggerFactory.getLogger(ModelConfiguration.class);

  /** Mock 适配器的显式取值。 */
  public static final String ADAPTER_MOCK = "mock";

  /** 关闭态适配器取值。 */
  public static final String ADAPTER_DISABLED = "disabled";

  /** 阿里云真实适配器取值。 */
  public static final String ADAPTER_ALIYUN = "aliyun";

  @Bean
  public ModelClient modelClient(ModelProperties properties) {
    ModelProperties config = properties == null ? new ModelProperties() : properties;
    if (!config.isEnabled()) {
      log.info("[模型] LLM 未启用（llm.enabled=false）：问答仅使用本地知识库直答，"
          + "需要生成时返回 LLM_DISABLED");
      return new DisabledModelClient("LLM 未启用");
    }
    if (config.isMockAdapter()) {
      log.warn("[模型] 已启用 Mock 适配器（llm.adapter=mock）：所有结果标记 modelMode=MOCK，"
          + "不代表真实大模型输出");
      return new MockModelClient();
    }
    if (config.isAliyunAdapter()) {
      return aliyunClient(config);
    }
    log.warn("[模型] 未支持的适配器类型 adapter={}：按 disabled 处理，不会静默切换到 Mock",
        config.getAdapter());
    return new DisabledModelClient("未支持的模型适配器：" + config.getAdapter());
  }

  /**
   * 装配阿里云真实适配器；任何一项前置条件不满足都 fail-closed 到 disabled。
   *
   * <p>为什么把协议校验放在最前面：协议是「请求长什么样」的唯一依据，协议没确认却先把
   * 地址/模型/密钥凑齐，只会在第一次真实调用时得到一个难解释的 400。
   */
  private ModelClient aliyunClient(ModelProperties config) {
    AliyunProtocol protocol =
        AliyunProtocol.resolve(config.getProtocol(), AliyunProtocol.OPENAI_COMPATIBLE);
    if (protocol == null) {
      log.warn("[模型] 未识别的协议 llm.protocol={}：已实现的协议为 {}，按 disabled 处理",
          config.getProtocol(), AliyunProtocol.implementedValues());
      return new DisabledModelClient("未识别的模型协议：" + config.getProtocol());
    }
    if (!protocol.isImplemented()) {
      log.warn("[模型] 协议 {} 尚未实现（未与真实接口确认）：按 disabled 处理",
          protocol.configValue());
      return new DisabledModelClient("模型协议尚未实现：" + protocol.configValue());
    }
    if (!config.isRealAdapterReady()) {
      log.warn("[模型] 阿里云适配器配置不完整，缺少 {}：不发起真实请求，按 disabled 处理",
          config.missingRealAdapterFields());
      return new DisabledModelClient("阿里云适配器配置不完整，缺少：" + config.missingRealAdapterFields());
    }
    try {
      AliyunDashScopeModelClient client = new AliyunDashScopeModelClient(
          config.getBaseUrl(), config.getModel(), config.getApiKey(), protocol,
          config.getConnectTimeoutMs(), config.getReadTimeoutMs());
      // toString 只包含 host/模型名/是否已配置凭据，不含密钥正文。
      log.info("[模型] 已装配阿里云真实适配器：{}", client);
      return client;
    } catch (IllegalArgumentException e) {
      // 不把异常内容原样抛出，避免配置细节进入响应；只保留安全摘要。
      log.warn("[模型] 阿里云适配器构造失败：{}", e.getMessage());
      return new DisabledModelClient("阿里云适配器配置非法：" + e.getMessage());
    }
  }
}
