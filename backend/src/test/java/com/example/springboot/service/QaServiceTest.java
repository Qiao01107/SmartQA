package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.springboot.dto.AnswerMode;
import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.QaRequest;
import com.example.springboot.dto.QaResponse;
import com.example.springboot.dto.QaStatus;
import com.example.springboot.dto.ResultType;
import com.example.springboot.dto.RetrievalResult;
import com.example.springboot.dto.RetrievalSource;
import com.example.springboot.dto.SourceStatus;
import com.example.springboot.model.ModelClient;
import com.example.springboot.model.ModelProperties;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;

/**
 * 编排层单测：验证输入校验、身份校验，以及 DIRECT / INSUFFICIENT / ERROR 三态的判定边界。
 *
 * <p>检索层被 Mock，因此断言的是「给定检索结果，编排层必须得出的结论」，
 * 不掺入任何数据库或图谱行为。
 */
@ExtendWith(MockitoExtension.class)
class QaServiceTest {

  private static final String USER = "13800000000";

  @Mock
  private RetrievalService retrievalService;

  @Mock
  private ModelClient modelClient;

  /** 默认配置：llm.enabled=false，模型未启用。 */
  private final ModelProperties modelProperties = new ModelProperties();

  private QaService qaService;

  @BeforeEach
  void setUp() {
    // 门禁与校验器使用真实实现，只 Mock 检索层与模型层：
    // 这样断言的是「给定检索结果，编排层必须得出的结论」。
    qaService = new QaService(retrievalService, new EvidenceGateService(), modelClient,
        modelProperties, new GeneratedAnswerValidator(),
        new ReliabilityService(org.mockito.Mockito.mock(
            com.example.springboot.dao.ModelCallEventMapper.class)));
  }

  private static QaRequest request(String question) {
    return new QaRequest(question, "req-1", false, null);
  }

  private static RetrievalResult directResult() {
    RetrievalResult result = new RetrievalResult();
    Evidence evidence = new Evidence();
    evidence.setEvidenceId("EV-1");
    evidence.setSourceType(RetrievalService.SOURCE_FAQ);
    evidence.setSourceId("1");
    evidence.setContent("计算机由硬件系统和软件系统组成");
    evidence.setRetrievalMethod("MYSQL_FAQ_EXACT");
    evidence.setRetrievedAt("2026-12-03T14:00:00+08:00");
    result.setEvidence(List.of(evidence));
    result.setDirectAnswer("计算机由硬件系统和软件系统组成");
    result.setAnswerSourceType(RetrievalService.SOURCE_FAQ);
    result.setSources(List.of(new RetrievalSource(RetrievalService.SOURCE_FAQ,
        SourceStatus.OK, 1, "命中标准答案")));
    return result;
  }

  private static RetrievalResult emptyResult() {
    RetrievalResult result = new RetrievalResult();
    result.setSources(List.of(
        RetrievalSource.empty(RetrievalService.SOURCE_FAQ, "无精确匹配"),
        RetrievalSource.empty(RetrievalService.SOURCE_TEMPLATE, "无模板命中"),
        RetrievalSource.empty(RetrievalService.SOURCE_GRAPH, "无图谱命中")));
    return result;
  }

  private static RetrievalResult failedResult() {
    RetrievalResult result = new RetrievalResult();
    result.setSources(List.of(
        RetrievalSource.failed(RetrievalService.SOURCE_FAQ, "标准问题库查询失败"),
        RetrievalSource.failed(RetrievalService.SOURCE_GRAPH, "图谱服务不可用")));
    return result;
  }

  @Test
  @DisplayName("空问题：400 / INVALID_ARGUMENT，且不触发检索")
  void rejectsEmptyQuestion() {
    QaResponse response = qaService.ask(request(""), USER);

    assertThat(response.getCode()).isEqualTo(400);
    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_INVALID_ARGUMENT);
    assertThat(response.getStatus()).isEqualTo(QaStatus.ERROR);
    assertThat(response.getAnswer()).isNull();
    verify(retrievalService, never()).retrieve(anyString());
  }

  @Test
  @DisplayName("纯空格问题：同样视为空问题")
  void rejectsBlankQuestion() {
    QaResponse response = qaService.ask(request("     \t  "), USER);

    assertThat(response.getCode()).isEqualTo(400);
    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_INVALID_ARGUMENT);
  }

  @Test
  @DisplayName("问题超长：超过 500 字直接拒绝，不进入检索")
  void rejectsTooLongQuestion() {
    String tooLong = "问".repeat(QaService.MAX_QUESTION_LENGTH + 1);

    QaResponse response = qaService.ask(request(tooLong), USER);

    assertThat(response.getCode()).isEqualTo(400);
    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_INVALID_ARGUMENT);
    assertThat(response.getMessage()).contains(String.valueOf(QaService.MAX_QUESTION_LENGTH));
    verify(retrievalService, never()).retrieve(anyString());
  }

  @Test
  @DisplayName("有可靠标准答案：SUCCESS + DIRECT + resultType=DIRECT，证据随响应返回")
  void returnsDirectWhenEvidenceIsEnough() {
    when(retrievalService.retrieve("计算机由什么组成")).thenReturn(directResult());

    QaResponse response = qaService.ask(request("  计算机由什么组成  "), USER);

    assertThat(response.getCode()).isEqualTo(200);
    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.DIRECT);
    assertThat(response.getResultType()).isEqualTo(ResultType.DIRECT);
    assertThat(response.getAnswer()).isEqualTo("计算机由硬件系统和软件系统组成");
    assertThat(response.getEvidence()).hasSize(1);
    assertThat(response.getEvidence().get(0).getSourceId()).isEqualTo("1");
    // 本阶段绝不产生 GENERATED。
    assertThat(response.getAnswerMode()).isNotEqualTo(AnswerMode.GENERATED);
  }

  @Test
  @DisplayName("检索源均可用但没有知识：INSUFFICIENT，answerMode 必须为空")
  void returnsInsufficientWhenNoKnowledge() {
    when(retrievalService.retrieve("火星上有水吗")).thenReturn(emptyResult());

    QaResponse response = qaService.ask(request("火星上有水吗"), USER);

    assertThat(response.getCode()).isEqualTo(200);
    assertThat(response.getStatus()).isEqualTo(QaStatus.INSUFFICIENT);
    assertThat(response.getResultType()).isEqualTo(ResultType.INSUFFICIENT);
    assertThat(response.getAnswerMode()).isNull();
    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_INSUFFICIENT_EVIDENCE);
  }

  @Test
  @DisplayName("检索源失败且拿不到答案：ERROR + 503，不伪装成「没有知识」")
  void returnsErrorWhenAllSourcesFailed() {
    when(retrievalService.retrieve("计算机由什么组成")).thenReturn(failedResult());

    QaResponse response = qaService.ask(request("计算机由什么组成"), USER);

    assertThat(response.getCode()).isEqualTo(503);
    assertThat(response.getStatus()).isEqualTo(QaStatus.ERROR);
    assertThat(response.getResultType()).isEqualTo(ResultType.ERROR);
    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_KNOWLEDGE_SOURCE_UNAVAILABLE);
    assertThat(response.getMessage()).contains("FAQ");
  }

  @Test
  @DisplayName("部分来源失败但拿到答案：仍为 SUCCESS，并在 sources 中保留失败来源")
  void partialFailureStillSucceeds() {
    RetrievalResult result = directResult();
    result.setSources(List.of(
        new RetrievalSource(RetrievalService.SOURCE_FAQ, SourceStatus.OK, 1, "命中标准答案"),
        RetrievalSource.failed(RetrievalService.SOURCE_GRAPH, "图谱服务不可用")));
    when(retrievalService.retrieve("计算机由什么组成")).thenReturn(result);

    QaResponse response = qaService.ask(request("计算机由什么组成"), USER);

    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getMessage()).contains("部分来源");
    assertThat(response.getSources()).extracting(RetrievalSource::getStatus)
        .contains(SourceStatus.FAILED);
  }

  @Test
  @DisplayName("编排层遇到意外异常：返回 ERROR，不抛 500、不伪造答案")
  void unexpectedExceptionBecomesError() {
    when(retrievalService.retrieve(anyString())).thenThrow(new IllegalStateException("boom"));

    QaResponse response = qaService.ask(request("计算机由什么组成"), USER);

    assertThat(response.getCode()).isEqualTo(503);
    assertThat(response.getStatus()).isEqualTo(QaStatus.ERROR);
    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_INTERNAL);
  }

  @Test
  @DisplayName("未认证：直接拒绝，不进入检索")
  void requiresAuthenticatedUser() {
    assertThatThrownBy(() -> qaService.ask(request("计算机由什么组成"), null))
        .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
  }

  @Test
  @DisplayName("请求体声明他人身份：403，且不进入检索")
  void rejectsCrossUserClaim() {
    QaRequest request = new QaRequest("计算机由什么组成", "req-2", false, "13900000000");

    assertThatThrownBy(() -> qaService.ask(request, USER))
        .isInstanceOf(AccessDeniedException.class);
    verify(retrievalService, never()).retrieve(anyString());
  }

  @Test
  @DisplayName("客户端未提供 requestId：服务端补齐，保证响应可关联")
  void generatesRequestIdWhenMissing() {
    when(retrievalService.retrieve(anyString())).thenReturn(directResult());

    QaResponse response = qaService.ask(new QaRequest("计算机由什么组成", "  ", false, null), USER);

    assertThat(response.getRequestId()).isNotBlank();
    assertThat(response.getRequestId()).isNotEqualTo("  ");
  }

  @Test
  @DisplayName("请求体为 null：按参数非法处理，而不是空指针")
  void nullRequestBodyIsInvalidArgument() {
    QaResponse response = qaService.ask(null, USER);

    assertThat(response.getCode()).isEqualTo(400);
    assertThat(response.getStatus()).isEqualTo(QaStatus.ERROR);
  }
}
