package com.example.springboot.model.aliyun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.example.springboot.dao.ModelCallEventMapper;
import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.GenerationAudit;
import com.example.springboot.model.MockModelClient;
import com.example.springboot.model.ModelClient;
import com.example.springboot.model.ModelErrorType;
import com.example.springboot.model.ModelMode;
import com.example.springboot.model.ModelProperties;
import com.example.springboot.model.ModelRequest;
import com.example.springboot.model.ModelResult;
import com.example.springboot.service.GeneratedAnswerValidator;
import com.example.springboot.service.ReliabilityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 阿里云适配器的本地 HTTP 桩测试。
 *
 * <p><b>这组测试证明什么、不证明什么</b>：
 * <ul>
 *   <li>证明：请求确实通过 HTTP 发出去了，方法/路径/Authorization/请求体符合 OpenAI 兼容协议；
 *       200/401/403/429/5xx/空体/坏 JSON/坏结构/超时分别被映射到既有错误分类；
 *       重试上限与超时预算生效；凭据不会出现在错误信息与 toString 里；伪造引用仍被校验层拦下；</li>
 *   <li><b>不证明</b>：与阿里云生产接口联调成功。桩服务器是本地 127.0.0.1 进程，
 *       模型名、路径、响应细节都是按「已声明的协议」构造的。<b>因此本组测试不得报告为「真实模型测试」</b>。</li>
 * </ul>
 */
class AliyunDashScopeModelClientStubTest {

  /** 假凭据：本地桩用的占位值，不对应任何真实账号。 */
  private static final String TEST_KEY = "stub-local-key-0000";

  private static final String MODEL = "test-chat-model";

  private static final String EVIDENCE_ID = "EV-1111aaaa";

  private static final String EVIDENCE_TEXT = "计算机由硬件系统和软件系统组成";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private StubHttpServer stub;

  private ModelRequest request;

  @BeforeEach
  void setUp() throws Exception {
    stub = new StubHttpServer();
    request = request(3000L);
  }

  @AfterEach
  void tearDown() {
    if (stub != null) {
      stub.close();
    }
  }

  // ------------------------------------------------------------------
  // 夹具
  // ------------------------------------------------------------------

  private static ModelRequest request(long timeoutMs) {
    Evidence evidence = new Evidence(EVIDENCE_ID, "FAQ", "1", EVIDENCE_TEXT, 0.9d,
        "MYSQL_FAQ_EXACT", "1", "2026-12-03", null);
    Set<String> allowed = new LinkedHashSet<>(List.of(EVIDENCE_ID));
    return new ModelRequest("req-stub-1", "计算机由什么组成", "你是知识问答助手，只能依据证据回答。",
        List.of(evidence), allowed, timeoutMs);
  }

  private AliyunDashScopeModelClient client(int connectMs, int readMs) {
    return new AliyunDashScopeModelClient(stub.baseUrl() + "/compatible-mode/v1", MODEL, TEST_KEY,
        AliyunProtocol.OPENAI_COMPATIBLE, connectMs, readMs);
  }

  /** 组装一个 OpenAI 兼容格式的响应体。 */
  private static String chatBody(String content) {
    ObjectNode root = MAPPER.createObjectNode();
    ArrayNode choices = root.putArray("choices");
    ObjectNode choice = choices.addObject();
    choice.put("index", 0);
    choice.putObject("message").put("role", "assistant").put("content", content);
    return root.toString();
  }

  /** 组装模型「按约定输出 JSON」的正文。 */
  private static String structuredContent(String answer, List<String> cited) {
    ObjectNode node = MAPPER.createObjectNode();
    node.put("answer", answer);
    ArrayNode ids = node.putArray("citedEvidenceIds");
    cited.forEach(ids::add);
    return node.toString();
  }

  private static String groundedAnswer() {
    return "计算机由硬件系统和软件系统组成。";
  }

  // ------------------------------------------------------------------
  // 1. 正常响应
  // ------------------------------------------------------------------

  @Test
  @DisplayName("正常响应：真实 HTTP 200 → success，modelMode=REAL，正文与引用被正确解析")
  void normalResponseIsParsedAsReal() {
    stub.enqueue(StubHttpServer.Planned.of(200,
        chatBody(structuredContent(groundedAnswer(), List.of(EVIDENCE_ID)))));

    ModelResult result = client(1000, 2000).generate(request);

    assertThat(result.isSuccess()).isTrue();
    assertThat(result.getModelMode()).isEqualTo(ModelMode.REAL);
    assertThat(result.getAnswer()).isEqualTo(groundedAnswer());
    assertThat(result.getCitedEvidenceIds()).containsExactly(EVIDENCE_ID);
    assertThat(result.getUpstreamStatus()).isEqualTo(200);
    assertThat(stub.hits()).isEqualTo(1);
  }

  @Test
  @DisplayName("请求结构：POST 到 /chat/completions，带 Bearer 凭据，body 含模型名与证据")
  void requestUsesOpenAiCompatibleShape() {
    stub.enqueue(StubHttpServer.Planned.of(200,
        chatBody(structuredContent(groundedAnswer(), List.of(EVIDENCE_ID)))));

    client(1000, 2000).generate(request);

    StubHttpServer.Recorded recorded = stub.lastRequest();
    assertThat(recorded).isNotNull();
    assertThat(recorded.method()).isEqualTo("POST");
    assertThat(recorded.path()).isEqualTo("/compatible-mode/v1/chat/completions");
    assertThat(recorded.authorization()).isEqualTo("Bearer " + TEST_KEY);
    assertThat(recorded.body())
        .contains("\"model\":\"" + MODEL + "\"")
        .contains("\"stream\":false")
        .contains(EVIDENCE_ID)
        .contains(EVIDENCE_TEXT)
        .contains("计算机由什么组成");
  }

  @Test
  @DisplayName("纯文本回答（模型未按 JSON 输出）：正文照用，引用从 EV- 标记中提取")
  void plainTextAnswerFallsBackToMarkerExtraction() {
    stub.enqueue(StubHttpServer.Planned.of(200,
        chatBody("计算机由硬件系统和软件系统组成（来源 " + EVIDENCE_ID + "）。")));

    ModelResult result = client(1000, 2000).generate(request);

    assertThat(result.isSuccess()).isTrue();
    assertThat(result.getAnswer()).contains("硬件系统");
    assertThat(result.getCitedEvidenceIds()).containsExactly(EVIDENCE_ID);
  }

  // ------------------------------------------------------------------
  // 2-6. 状态码与超时分类
  // ------------------------------------------------------------------

  @Test
  @DisplayName("读取超时 → TIMEOUT，且耗时受调用预算约束")
  void readTimeoutMapsToTimeout() {
    stub.enqueue(StubHttpServer.Planned.delayed(200, chatBody("迟到的回答"), 1500L));

    long startedAt = System.currentTimeMillis();
    ModelResult result = client(1000, 400).generate(request(400L));
    long elapsed = System.currentTimeMillis() - startedAt;

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.TIMEOUT);
    assertThat(elapsed).isLessThan(1400L);
  }

  @Test
  @DisplayName("429 → RATE_LIMITED，并如实记录上游状态码")
  void rateLimitedIsClassified() {
    stub.enqueue(StubHttpServer.Planned.of(429, "{\"error\":{\"message\":\"Throttling\"}}"));

    ModelResult result = client(1000, 2000).generate(request);

    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.RATE_LIMITED);
    assertThat(result.getUpstreamStatus()).isEqualTo(429);
    assertThat(result.isSuccess()).isFalse();
  }

  @Test
  @DisplayName("500 → UPSTREAM_SERVER_ERROR")
  void serverErrorIsClassified() {
    stub.enqueue(StubHttpServer.Planned.of(500, "{\"error\":\"internal\"}"));

    ModelResult result = client(1000, 2000).generate(request);

    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.UPSTREAM_SERVER_ERROR);
    assertThat(result.getUpstreamStatus()).isEqualTo(500);
  }

  @Test
  @DisplayName("401 → AUTH_FAILED（不可重试）")
  void unauthorizedIsAuthFailed() {
    stub.enqueue(StubHttpServer.Planned.of(401, "{\"error\":\"invalid api key\"}"));

    ModelResult result = client(1000, 2000).generate(request);

    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.AUTH_FAILED);
    assertThat(ReliabilityService.isRetryable(result)).isFalse();
  }

  @Test
  @DisplayName("403 → AUTH_FAILED，且与 401 归为同类（权限不足同样不该重试）")
  void forbiddenIsAuthFailed() {
    stub.enqueue(StubHttpServer.Planned.of(403, "{\"error\":\"forbidden\"}"));

    ModelResult result = client(1000, 2000).generate(request);

    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.AUTH_FAILED);
    assertThat(result.getUpstreamStatus()).isEqualTo(403);
    assertThat(ReliabilityService.isAuthFailure(result)).isTrue();
  }

  // ------------------------------------------------------------------
  // 7-9. 响应体异常
  // ------------------------------------------------------------------

  @Test
  @DisplayName("200 但响应体为空 → EMPTY_RESPONSE（不是一个「短回答」）")
  void emptyBodyIsEmptyResponse() {
    stub.enqueue(StubHttpServer.Planned.of(200, ""));

    ModelResult result = client(1000, 2000).generate(request);

    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.EMPTY_RESPONSE);
    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getAnswer()).isNull();
  }

  @Test
  @DisplayName("非法 JSON → INVALID_STRUCTURE，不把响应体当答案")
  void invalidJsonIsInvalidStructure() {
    stub.enqueue(StubHttpServer.Planned.of(200, "<html>502 Bad Gateway</html>"));

    ModelResult result = client(1000, 2000).generate(request);

    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.INVALID_STRUCTURE);
    assertThat(result.getAnswer()).isNull();
  }

  @Test
  @DisplayName("结构非法（choices 为空 / 缺 message.content）→ INVALID_STRUCTURE")
  void invalidStructureIsRejected() {
    stub.enqueue(StubHttpServer.Planned.of(200, "{\"choices\":[]}"));
    assertThat(client(1000, 2000).generate(request).getErrorType())
        .isEqualTo(ModelErrorType.INVALID_STRUCTURE);

    stub.enqueue(StubHttpServer.Planned.of(200, "{\"choices\":[{\"index\":0}]}"));
    assertThat(client(1000, 2000).generate(request).getErrorType())
        .isEqualTo(ModelErrorType.INVALID_STRUCTURE);

    stub.enqueue(StubHttpServer.Planned.of(200,
        "{\"choices\":[{\"message\":{\"content\":{\"answer\":\"对象而非字符串\"}}}]}"));
    assertThat(client(1000, 2000).generate(request).getErrorType())
        .isEqualTo(ModelErrorType.INVALID_STRUCTURE);
  }

  // ------------------------------------------------------------------
  // 10. 伪造证据 ID：适配器透传，校验层拒绝
  // ------------------------------------------------------------------

  @Test
  @DisplayName("伪造证据 ID：适配器如实透传，GeneratedAnswerValidator 仍然拒绝（未绕过校验）")
  void forgedEvidenceIdIsPassedThroughAndRejectedByValidator() {
    String forged = "EV-FORGED-0001";
    stub.enqueue(StubHttpServer.Planned.of(200,
        chatBody(structuredContent(groundedAnswer(), List.of(EVIDENCE_ID, forged)))));

    ModelResult result = client(1000, 2000).generate(request);

    // 适配器不替校验层做过滤：模型写了什么就返回什么。
    assertThat(result.isSuccess()).isTrue();
    assertThat(result.getCitedEvidenceIds()).contains(EVIDENCE_ID, forged);

    GenerationAudit audit = new GeneratedAnswerValidator().audit(result, request);
    assertThat(audit.isValid()).isFalse();
    assertThat(audit.getErrorCode()).isEqualTo(GenerationAudit.FORGED_CITATION);
    assertThat(audit.getMessage()).contains(forged);
  }

  // ------------------------------------------------------------------
  // 11-12. 重试上限与超时预算
  // ------------------------------------------------------------------

  @Test
  @DisplayName("重试上限：上游持续 500 时只重试 1 次（共 2 次请求），不会打满上游")
  void retryLimitIsEnforced() {
    stub.repeat(StubHttpServer.Planned.of(500, "{\"error\":\"boom\"}"));

    ModelProperties properties = new ModelProperties();
    properties.setEnabled(true);
    properties.setAdapter("aliyun");
    properties.setMaxRetries(3); // 配置要求 3 次，也必须被硬上限压回 1 次

    ReliabilityService reliability = new ReliabilityService(mock(ModelCallEventMapper.class));
    ReliabilityService.Attempt attempt = reliability.call(client(1000, 2000), request(5000L), properties);

    assertThat(attempt.result().getErrorType()).isEqualTo(ModelErrorType.UPSTREAM_SERVER_ERROR);
    assertThat(attempt.retryCount()).isEqualTo(ReliabilityService.MAX_RETRIES);
    assertThat(stub.hits()).isEqualTo(1 + ReliabilityService.MAX_RETRIES);
  }

  @Test
  @DisplayName("超时预算：上游比预算慢得多时，整次调用在预算附近结束，不会拖到读取超时")
  void callBudgetBoundsTotalTime() {
    stub.enqueue(StubHttpServer.Planned.delayed(200, chatBody("慢响应"), 3000L));

    long startedAt = System.currentTimeMillis();
    ModelResult result = client(1000, 5000).generate(request(400L));
    long elapsed = System.currentTimeMillis() - startedAt;

    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.TIMEOUT);
    assertThat(elapsed).isLessThan(2500L);
  }

  // ------------------------------------------------------------------
  // 13. 凭据脱敏
  // ------------------------------------------------------------------

  @Test
  @DisplayName("API Key 脱敏：上游回显 key、toString、错误信息里都不出现凭据正文")
  void apiKeyNeverLeaks() {
    String echoed = "{\"error\":\"invalid key: " + TEST_KEY + "\",\"requestId\":\"req-9\"}";
    stub.enqueue(StubHttpServer.Planned.of(401, echoed));

    AliyunDashScopeModelClient client = client(1000, 2000);
    ModelResult result = client.generate(request);

    assertThat(result.getUpstreamStatus()).isEqualTo(401);
    assertThat(result.getErrorMessage()).doesNotContain(TEST_KEY);
    assertThat(client.toString()).doesNotContain(TEST_KEY).contains("apiKey=<configured>");
    // 反向确认：凭据确实通过 header 发出去了（否则「不泄露」就没有意义）。
    assertThat(stub.lastRequest().authorization()).isEqualTo("Bearer " + TEST_KEY);
  }

  // ------------------------------------------------------------------
  // 14-16. 装配与配置的 fail-closed 行为
  // ------------------------------------------------------------------

  @Test
  @DisplayName("缺少凭据：构造阶段就拒绝（不存在「先发请求再报错」的路径）")
  void missingApiKeyFailsAtConstruction() {
    assertThatThrownBy(() -> new AliyunDashScopeModelClient(stub.baseUrl(), MODEL, "  ",
        AliyunProtocol.OPENAI_COMPATIBLE, 1000, 2000))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("LLM_API_KEY");
    assertThat(stub.hits()).isZero();
  }

  @Test
  @DisplayName("未实现的协议：构造阶段拒绝，不会按错误格式发请求")
  void unimplementedProtocolIsRejected() {
    assertThatThrownBy(() -> new AliyunDashScopeModelClient(stub.baseUrl(), MODEL, TEST_KEY,
        AliyunProtocol.DASHSCOPE_NATIVE, 1000, 2000))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("协议不可用");
    assertThat(stub.hits()).isZero();
  }

  @Test
  @DisplayName("Endpoint 推导：带路径/带斜杠/已带完整路径三种写法都落到 /chat/completions")
  void endpointResolutionIsTolerant() {
    assertThat(AliyunDashScopeModelClient.resolveEndpoint("https://host/v1").toString())
        .isEqualTo("https://host/v1/chat/completions");
    assertThat(AliyunDashScopeModelClient.resolveEndpoint("https://host/v1/").toString())
        .isEqualTo("https://host/v1/chat/completions");
    assertThat(AliyunDashScopeModelClient.resolveEndpoint("https://host/v1/chat/completions").toString())
        .isEqualTo("https://host/v1/chat/completions");
    assertThatThrownBy(() -> AliyunDashScopeModelClient.resolveEndpoint("ftp://host"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  // ------------------------------------------------------------------
  // 17-18. 模式标记与无证据短路
  // ------------------------------------------------------------------

  @Test
  @DisplayName("模式标记：真实调用恒为 REAL，Mock 恒为 MOCK，两者不会互相冒充")
  void modelModeIsNeverFaked() {
    stub.enqueue(StubHttpServer.Planned.of(200,
        chatBody(structuredContent(groundedAnswer(), List.of(EVIDENCE_ID)))));
    ModelClient real = client(1000, 2000);
    assertThat(real.generate(request).getModelMode()).isEqualTo(ModelMode.REAL);

    ModelClient mock = new MockModelClient();
    assertThat(mock.generate(request).getModelMode()).isEqualTo(ModelMode.MOCK);

    // 真实调用失败时也必须标 REAL（是一次真实的失败尝试），不能退化成 MOCK/DISABLED 掩盖问题。
    stub.enqueue(StubHttpServer.Planned.of(503, "{\"error\":\"unavailable\"}"));
    assertThat(real.generate(request).getModelMode()).isEqualTo(ModelMode.REAL);
  }

  @Test
  @DisplayName("无证据：直接返回 NO_EVIDENCE，不发起任何网络请求")
  void noEvidenceShortCircuitsWithoutNetwork() {
    ModelRequest empty = new ModelRequest("req-empty", "无证据问题", "系统指令",
        List.of(), Set.of(), 3000L);

    ModelResult result = client(1000, 2000).generate(empty);

    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.NO_EVIDENCE);
    assertThat(stub.hits()).isZero();
  }
}
