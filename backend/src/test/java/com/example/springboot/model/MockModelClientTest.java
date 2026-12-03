package com.example.springboot.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.springboot.dto.Evidence;
import com.example.springboot.service.RetrievalService;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Mock 模型适配器契约测试。
 *
 * <p>两类断言同样重要：
 * <ol>
 *   <li><b>正常场景</b>必须只用本次请求的真实证据生成，引用真实证据 ID；</li>
 *   <li><b>故障场景</b>必须明确失败（success=false + errorType），不能被包装成成功；
 *       且任何结果都不得标 {@link ModelMode#REAL}。</li>
 * </ol>
 */
class MockModelClientTest {

  private static final String REQUEST_ID = "req-mock-1";
  private static final long TIMEOUT_MS = 2000L;

  private static Evidence evidence(String id, String sourceType, String content) {
    Evidence item = new Evidence();
    item.setEvidenceId(id);
    item.setSourceType(sourceType);
    item.setSourceId("1");
    item.setContent(content);
    item.setRetrievalMethod("TEST");
    return item;
  }

  private static ModelRequest request(Evidence... evidence) {
    List<Evidence> list = List.of(evidence);
    Set<String> allowed = list.stream().map(Evidence::getEvidenceId)
        .collect(java.util.stream.Collectors.toSet());
    return new ModelRequest(REQUEST_ID, "张三的职称是什么", "只能依据给定证据回答，禁止编造来源",
        list, allowed, TIMEOUT_MS);
  }

  private static ModelRequest graphRequest() {
    return request(
        evidence("EV-A1", RetrievalService.SOURCE_GRAPH, "张三的职称是教授"),
        evidence("EV-A2", RetrievalService.SOURCE_GRAPH, "张三所属的学院是计算机学院"));
  }

  @Test
  @DisplayName("正常生成：回答来自本次请求的真实证据，引用真实证据 ID，标记 MOCK")
  void normalGenerationUsesRealEvidence() {
    ModelResult result = new MockModelClient().generate(graphRequest());

    assertThat(result.isSuccess()).isTrue();
    assertThat(result.getModelMode()).isEqualTo(ModelMode.MOCK);
    assertThat(result.getAnswer()).contains("张三的职称是教授");
    assertThat(result.getCitedEvidenceIds()).containsExactly("EV-A1", "EV-A2");
    assertThat(result.getUpstreamStatus()).isEqualTo(200);
    assertThat(result.getLatencyMs()).isGreaterThanOrEqualTo(0);
  }

  @Test
  @DisplayName("正常生成不硬编码知识：证据换成别的主题时，答案随之改变")
  void normalGenerationIsNotHardcoded() {
    ModelRequest weather = request(
        evidence("EV-B1", RetrievalService.SOURCE_GRAPH, "今天天气是晴天"),
        evidence("EV-B2", RetrievalService.SOURCE_GRAPH, "今天气温是二十度"));

    ModelResult result = new MockModelClient().generate(weather);

    assertThat(result.getAnswer()).contains("今天天气是晴天");
    assertThat(result.getAnswer()).doesNotContain("职称").doesNotContain("教授");
  }

  @Test
  @DisplayName("空响应：success=false + EMPTY_RESPONSE，不产生可用答案")
  void emptyResponse() {
    ModelResult result = new MockModelClient(MockScenario.EMPTY_RESPONSE).generate(graphRequest());

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.EMPTY_RESPONSE);
    assertThat(result.getAnswer()).isNull();
    assertThat(result.getModelMode()).isEqualTo(ModelMode.MOCK);
  }

  @Test
  @DisplayName("非法结构：success=false + INVALID_STRUCTURE，引用列表为空")
  void invalidStructure() {
    ModelResult result = new MockModelClient(MockScenario.INVALID_STRUCTURE)
        .generate(graphRequest());

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.INVALID_STRUCTURE);
    assertThat(result.getCitedEvidenceIds()).isEmpty();
  }

  @Test
  @DisplayName("超时：success=false + TIMEOUT，且耗时有界（不真的挂住线程）")
  void timeoutIsBoundedAndExplicit() {
    long startedAt = System.nanoTime();
    ModelResult result = new MockModelClient(MockScenario.TIMEOUT).generate(graphRequest());
    long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.TIMEOUT);
    assertThat(result.getErrorMessage()).contains(String.valueOf(TIMEOUT_MS));
    assertThat(elapsedMs).isLessThan(1000L);
    assertThat(result.getModelMode()).isEqualTo(ModelMode.MOCK);
  }

  @Test
  @DisplayName("HTTP 429：success=false + RATE_LIMITED，状态码如实记录")
  void rateLimited429() {
    ModelResult result = new MockModelClient(MockScenario.RATE_LIMITED_429)
        .generate(graphRequest());

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.RATE_LIMITED);
    assertThat(result.getUpstreamStatus()).isEqualTo(429);
  }

  @Test
  @DisplayName("HTTP 5xx：success=false + UPSTREAM_SERVER_ERROR")
  void serverError5xx() {
    ModelResult result = new MockModelClient(MockScenario.SERVER_ERROR_5XX)
        .generate(graphRequest());

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.UPSTREAM_SERVER_ERROR);
    assertThat(result.getUpstreamStatus()).isEqualTo(503);
  }

  @Test
  @DisplayName("HTTP 401：success=false + AUTH_FAILED（不可重试）")
  void authFailed401() {
    ModelResult result = new MockModelClient(MockScenario.AUTH_FAILED_401)
        .generate(graphRequest());

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.AUTH_FAILED);
    assertThat(result.getUpstreamStatus()).isEqualTo(401);
  }

  @Test
  @DisplayName("HTTP 403：success=false + AUTH_FAILED，与 401 区分状态码")
  void authFailed403() {
    ModelResult result = new MockModelClient(MockScenario.AUTH_FAILED_403)
        .generate(graphRequest());

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.AUTH_FAILED);
    assertThat(result.getUpstreamStatus()).isEqualTo(403);
  }

  @Test
  @DisplayName("伪造证据 ID：正文仍基于真实证据，但引用混入不存在的 ID（交由校验层拒绝）")
  void forgedEvidenceIdIsExposedForValidation() {
    ModelResult result = new MockModelClient(MockScenario.FORGED_EVIDENCE_ID)
        .generate(graphRequest());

    assertThat(result.isSuccess()).isTrue();
    assertThat(result.getCitedEvidenceIds())
        .contains("EV-A1", "EV-A2", MockModelClient.FORGED_EVIDENCE_ID);
    // Mock 只负责如实产出「模型说了什么」，是否合法由编排层校验——这里不能自己吞掉。
    assertThat(result.getCitedEvidenceIds()).doesNotContain("EV-NOT-EXIST");
  }

  @Test
  @DisplayName("无证据仍被要求生成：必须拒绝，返回 NO_EVIDENCE，不凭空作答")
  void noEvidenceIsRejected() {
    ModelRequest empty = new ModelRequest(REQUEST_ID, "张三的职称是什么", "指令", List.of(),
        Set.of(), TIMEOUT_MS);

    ModelResult result = new MockModelClient().generate(empty);

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.NO_EVIDENCE);
    assertThat(result.getAnswer()).isNull();
  }

  @Test
  @DisplayName("请求为 null：按无证据处理，不抛空指针")
  void nullRequestIsNoEvidence() {
    ModelResult result = new MockModelClient().generate(null);

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.NO_EVIDENCE);
  }

  @Test
  @DisplayName("任何场景都不得把结果标为 REAL")
  void neverReportsRealMode() {
    for (MockScenario scenario : MockScenario.values()) {
      ModelResult result = new MockModelClient(scenario).generate(graphRequest());
      assertThat(result.getModelMode()).isNotEqualTo(ModelMode.REAL);
      assertThat(result.getModelMode()).isEqualTo(ModelMode.MOCK);
    }
  }

  @Test
  @DisplayName("未启用模型：DisabledModelClient 只返回 DISABLED，不产生答案")
  void disabledClientNeverGenerates() {
    ModelResult result = new DisabledModelClient().generate(graphRequest());

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getErrorType()).isEqualTo(ModelErrorType.DISABLED);
    assertThat(result.getModelMode()).isEqualTo(ModelMode.DISABLED);
    assertThat(result.getAnswer()).isNull();
  }
}
