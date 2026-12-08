package com.example.springboot.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.springboot.model.aliyun.AliyunDashScopeModelClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * 模型装配规则测试。
 *
 * <p>核心目的只有一个：把「默认不启用、Mock 必须显式开启、未知适配器不静默变 Mock」
 * 这三条规则固化成测试，防止后续阶段为了调通链路偷偷放宽。
 */
class ModelConfigurationTest {

  /**
   * 显式把 LLM 配置清空再跑：本机 .env 可能已开启真实模型，
   * 若直接继承环境变量，「默认关闭」「缺凭据」这类用例会被环境污染成假失败。
   * 各用例自己的 withPropertyValues 会覆盖这里的默认值。
   */
  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withUserConfiguration(ModelConfiguration.class)
      .withPropertyValues(
          "llm.enabled=false",
          "llm.adapter=disabled",
          "llm.base-url=",
          "llm.model=",
          "llm.api-key=");

  @Test
  @DisplayName("默认配置（未显式开启）：装配 DisabledModelClient，普通运行不会拿到 Mock")
  void defaultIsDisabled() {
    runner.run(context -> {
      assertThat(context).hasSingleBean(ModelClient.class);
      assertThat(context.getBean(ModelClient.class)).isInstanceOf(DisabledModelClient.class);
      assertThat(context.getBean(ModelProperties.class).isEnabled()).isFalse();
    });
  }

  @Test
  @DisplayName("llm.enabled=true 且 adapter=mock：装配 MockModelClient")
  void mockAdapterIsExplicit() {
    runner.withPropertyValues("llm.enabled=true", "llm.adapter=mock").run(context -> {
      assertThat(context.getBean(ModelClient.class)).isInstanceOf(MockModelClient.class);
      assertThat(context.getBean(ModelClient.class).generate(null).getModelMode())
          .isEqualTo(ModelMode.MOCK);
    });
  }

  @Test
  @DisplayName("adapter 未知：按 disabled 处理，不静默切换成 Mock")
  void unknownAdapterIsNotMock() {
    runner.withPropertyValues("llm.enabled=true", "llm.adapter=some-vendor").run(context -> {
      assertThat(context.getBean(ModelClient.class)).isInstanceOf(DisabledModelClient.class);
      assertThat(context.getBean(ModelClient.class).generate(null).getErrorType())
          .isEqualTo(ModelErrorType.DISABLED);
    });
  }

  @Test
  @DisplayName("aliyun 但缺凭据：fail-closed 到 disabled，不发起真实请求、不启用 REAL")
  void aliyunWithoutApiKeyIsDisabled() {
    runner.withPropertyValues(
        "llm.enabled=true",
        "llm.adapter=aliyun",
        "llm.base-url=http://127.0.0.1:1/compatible-mode/v1",
        "llm.model=some-model").run(context -> {
          ModelClient client = context.getBean(ModelClient.class);
          assertThat(client).isInstanceOf(DisabledModelClient.class);
          assertThat(client.generate(null).getModelMode()).isEqualTo(ModelMode.DISABLED);
        });
  }

  @Test
  @DisplayName("aliyun 但缺 endpoint：同样 fail-closed 到 disabled")
  void aliyunWithoutEndpointIsDisabled() {
    runner.withPropertyValues(
        "llm.enabled=true",
        "llm.adapter=aliyun",
        "llm.model=some-model",
        "llm.api-key=fake-key-for-test-only").run(context ->
        assertThat(context.getBean(ModelClient.class)).isInstanceOf(DisabledModelClient.class));
  }

  @Test
  @DisplayName("aliyun 配置齐全 + 已实现协议：装配真实适配器（不伪装成 Mock）")
  void aliyunWithFullConfigUsesRealAdapter() {
    runner.withPropertyValues(
        "llm.enabled=true",
        "llm.adapter=aliyun",
        "llm.protocol=openai-compatible",
        "llm.base-url=https://example.invalid/compatible-mode/v1",
        "llm.model=some-model",
        "llm.api-key=fake-key-for-test-only").run(context -> {
          assertThat(context.getBean(ModelClient.class))
              .isInstanceOf(AliyunDashScopeModelClient.class);
          assertThat(context.getBean(ModelClient.class).toString()).doesNotContain("fake-key-for-test-only");
        });
  }

  @Test
  @DisplayName("aliyun + 未实现协议：拒绝装配，不猜测请求格式")
  void aliyunWithUnimplementedProtocolIsDisabled() {
    runner.withPropertyValues(
        "llm.enabled=true",
        "llm.adapter=aliyun",
        "llm.protocol=dashscope-native",
        "llm.base-url=https://example.invalid/api/v1",
        "llm.model=some-model",
        "llm.api-key=fake-key-for-test-only").run(context ->
        assertThat(context.getBean(ModelClient.class)).isInstanceOf(DisabledModelClient.class));
  }

  @Test
  @DisplayName("关闭态：即使 adapter=mock，只要 enabled=false 也必须保持禁用")
  void disabledWinsOverMockAdapter() {
    runner.withPropertyValues("llm.enabled=false", "llm.adapter=mock").run(context ->
        assertThat(context.getBean(ModelClient.class)).isInstanceOf(DisabledModelClient.class));
  }

  @Test
  @DisplayName("超时与重试参数越界时收敛到合法区间")
  void timeoutsAreClamped() {
    runner.withPropertyValues(
        "llm.connect-timeout-ms=999999",
        "llm.read-timeout-ms=-5",
        "llm.call-budget-ms=999999",
        "llm.max-retries=99").run(context -> {
          ModelProperties properties = context.getBean(ModelProperties.class);
          assertThat(properties.getConnectTimeoutMs()).isEqualTo(10_000);
          assertThat(properties.getReadTimeoutMs()).isEqualTo(15000);
          assertThat(properties.getCallBudgetMs()).isEqualTo(120_000);
          assertThat(properties.getMaxRetries()).isEqualTo(3);
        });
  }

  @Test
  @DisplayName("配置描述不泄露密钥，只说明是否已配置")
  void toStringDoesNotLeakApiKey() {
    ModelProperties properties = new ModelProperties();
    properties.setApiKey("sk-should-never-be-logged");
    properties.setBaseUrl("https://example.invalid/v1");

    assertThat(properties.toString()).doesNotContain("sk-should-never-be-logged")
        .contains("apiKey=<configured>");
    assertThat(properties.hasApiKey()).isTrue();
  }
}
