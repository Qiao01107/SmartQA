package com.example.springboot.model;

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
 *   <li>其它 adapter 取值 → 同样装配 {@link DisabledModelClient} 并告警。
 *       本阶段<b>不创建</b>任何供应商适配器：真实协议未确定前不预建占位实现，
 *       以免出现「类存在但从未被验证」的假能力。</li>
 * </ol>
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
    log.warn("[模型] 未支持的适配器类型 adapter={}：按 disabled 处理，不会静默切换到 Mock",
        config.getAdapter());
    return new DisabledModelClient("未支持的模型适配器：" + config.getAdapter());
  }
}
