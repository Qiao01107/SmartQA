package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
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
import com.example.springboot.model.MockModelClient;
import com.example.springboot.model.MockScenario;
import com.example.springboot.model.ModelClient;
import com.example.springboot.model.ModelErrorType;
import com.example.springboot.model.ModelMode;
import com.example.springboot.model.ModelProperties;
import com.example.springboot.model.ModelResult;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 生成分支集成测试：门禁（真实实现）+ 编排 + Mock 模型。
 *
 * <p>重点验证四件事：
 * <ol>
 *   <li>只有「无直接答案 + 证据充分 + 模型启用」才允许调用模型，其余分支一次都不能调；</li>
 *   <li>模型关闭/未就绪时明确标注 {@code LLM_DISABLED}，并按降级语义给出知识库原文，
 *       既不谎称知识不足，也不冒充生成结果；</li>
 *   <li>模型失败、空响应、伪造引用、未使用引用一律不得变成 SUCCESS + GENERATED；</li>
 *   <li>生成成功时返回的证据必须是本次检索中真实存在、且被模型实际引用的那几条。</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
class QaServiceGenerationTest {

  private static final String USER = "13800000000";
  // 通用知识问题：身份护栏会拦截「姓名 + 职称」类问题，本测试关注编排分支，故避开人名。
  private static final String QUESTION = "软件工程包含哪些课程";

  @Mock
  private RetrievalService retrievalService;

  private final ModelProperties properties = new ModelProperties();
  private final GeneratedAnswerValidator validator = new GeneratedAnswerValidator();
  private final EvidenceGateService gate = new EvidenceGateService();

  private ModelClient modelClient;

  @BeforeEach
  void setUp() {
    modelClient = new MockModelClient();
  }

  private QaService service() {
    return new QaService(retrievalService, gate, modelClient, properties, validator,
        new ReliabilityService(org.mockito.Mockito.mock(
            com.example.springboot.dao.ModelCallEventMapper.class)));
  }

  private static QaRequest request() {
    return new QaRequest(QUESTION, "req-gen-1", false, null);
  }

  private static Evidence evidence(String id, String type, String content, String snapshot) {
    Evidence item = new Evidence();
    item.setEvidenceId(id);
    item.setSourceType(type);
    item.setSourceId("bid:1|rel:5:x:0|bid:2");
    item.setContent(content);
    item.setRetrievalMethod("TEST");
    item.setRetrievedAt("2026-12-03T18:00:00+08:00");
    item.setSourceSnapshot(snapshot);
    return item;
  }

  /** 两个真实图谱证据、但没有可直接使用的完整答案。 */
  private static RetrievalResult evidenceWithoutDirectAnswer() {
    RetrievalResult result = new RetrievalResult();
    result.setEvidence(List.of(
        evidence("EV-G1", RetrievalService.SOURCE_GRAPH, "张三的职称是教授", "(张三)-[职称]->(教授)"),
        evidence("EV-G2", RetrievalService.SOURCE_GRAPH, "张三所属的学院是计算机学院",
            "(张三)-[所属]->(计算机学院)")));
    result.setSources(List.of(
        RetrievalSource.empty(RetrievalService.SOURCE_FAQ, "无精确匹配"),
        RetrievalSource.empty(RetrievalService.SOURCE_TEMPLATE, "无模板命中"),
        new RetrievalSource(RetrievalService.SOURCE_GRAPH, SourceStatus.OK, 2, "命中图谱关系")));
    return result;
  }

  private static RetrievalResult directAnswerResult() {
    RetrievalResult result = new RetrievalResult();
    result.setEvidence(List.of(evidence("EV-D1", RetrievalService.SOURCE_GRAPH, "张三的职称是教授",
        "(张三)-[职称]->(教授)")));
    result.setDirectAnswer("张三的职称是教授");
    result.setAnswerSourceType(RetrievalService.SOURCE_GRAPH);
    result.setSources(List.of(
        new RetrievalSource(RetrievalService.SOURCE_GRAPH, SourceStatus.OK, 1, "命中图谱关系")));
    return result;
  }

  private static RetrievalResult noEvidenceResult() {
    RetrievalResult result = new RetrievalResult();
    result.setSources(List.of(
        RetrievalSource.empty(RetrievalService.SOURCE_FAQ, "无精确匹配"),
        RetrievalSource.empty(RetrievalService.SOURCE_TEMPLATE, "无模板命中"),
        RetrievalSource.empty(RetrievalService.SOURCE_GRAPH, "无图谱命中")));
    return result;
  }

  @Test
  @DisplayName("DIRECT：即使模型可用也绝不调用模型（不得为凑调用量把直答改成生成）")
  void directNeverCallsModel() {
    properties.setEnabled(true);
    ModelClient probe = mock(ModelClient.class);
    modelClient = probe;
    when(retrievalService.retrieve(anyString())).thenReturn(directAnswerResult());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.DIRECT);
    assertThat(response.getResultType()).isEqualTo(ResultType.DIRECT);
    assertThat(response.getModelMode()).isNull();
    verify(probe, never()).generate(any());
  }

  @Test
  @DisplayName("INSUFFICIENT：没有证据时不调用模型")
  void insufficientNeverCallsModel() {
    properties.setEnabled(true);
    ModelClient probe = mock(ModelClient.class);
    modelClient = probe;
    when(retrievalService.retrieve(anyString())).thenReturn(noEvidenceResult());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getStatus()).isEqualTo(QaStatus.INSUFFICIENT);
    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_INSUFFICIENT_EVIDENCE);
    verify(probe, never()).generate(any());
  }

  @Test
  @DisplayName("ERROR：检索来源失效时不调用模型，也不伪装成知识不足")
  void sourceFailureNeverCallsModel() {
    properties.setEnabled(true);
    ModelClient probe = mock(ModelClient.class);
    modelClient = probe;
    RetrievalResult failed = new RetrievalResult();
    failed.setSources(List.of(
        RetrievalSource.failed(RetrievalService.SOURCE_FAQ, "查询失败"),
        RetrievalSource.failed(RetrievalService.SOURCE_GRAPH, "图谱不可用")));
    when(retrievalService.retrieve(anyString())).thenReturn(failed);

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getCode()).isEqualTo(503);
    assertThat(response.getStatus()).isEqualTo(QaStatus.ERROR);
    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_KNOWLEDGE_SOURCE_UNAVAILABLE);
    verify(probe, never()).generate(any());
  }

  @Test
  @DisplayName("证据矛盾：判为 INSUFFICIENT 且不调用模型（不用模型掩盖数据冲突）")
  void conflictingEvidenceDoesNotGenerate() {
    properties.setEnabled(true);
    ModelClient probe = mock(ModelClient.class);
    modelClient = probe;
    RetrievalResult conflicted = new RetrievalResult();
    conflicted.setEvidence(List.of(
        evidence("EV-C1", RetrievalService.SOURCE_GRAPH, "张三的职称是教授", "(张三)-[职称]->(教授)"),
        evidence("EV-C2", RetrievalService.SOURCE_GRAPH, "张三的职称是副教授", "(张三)-[职称]->(副教授)")));
    conflicted.setSources(List.of(
        new RetrievalSource(RetrievalService.SOURCE_GRAPH, SourceStatus.OK, 2, "命中图谱关系")));
    when(retrievalService.retrieve(anyString())).thenReturn(conflicted);

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getStatus()).isEqualTo(QaStatus.INSUFFICIENT);
    assertThat(response.getAnswer()).contains("矛盾");
    verify(probe, never()).generate(any());
  }

  @Test
  @DisplayName("模型未启用：提示模型不可用，同时用知识库原文（图谱优先）降级作答")
  void llmDisabledReturnsExplicitStatus() {
    properties.setEnabled(false);
    ModelClient probe = mock(ModelClient.class);
    modelClient = probe;
    when(retrievalService.retrieve(anyString())).thenReturn(evidenceWithoutDirectAnswer());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getCode()).isEqualTo(200);
    // 不再只丢一句「模型未启用」：按 M4 降级语义作答，用户仍能拿到知识库原文。
    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
    assertThat(response.getResultType()).isEqualTo(ResultType.FALLBACK);
    assertThat(response.isDegraded()).isTrue();
    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_LLM_DISABLED);
    assertThat(response.getAnswer()).startsWith(QaService.FALLBACK_PREFIX);
    assertThat(response.getAnswer()).contains("张三的职称是教授");
    assertThat(response.getMessage()).contains("模型生成不可用");
    assertThat(response.getModelMode()).isEqualTo(ModelMode.DISABLED.name());
    // 证据仍然返回给用户，便于前端提示「有资料但无法生成」。
    assertThat(response.getEvidence()).hasSize(2);
    verify(probe, never()).generate(any());
  }

  @Test
  @DisplayName("证据充分 + Mock 启用：生成成功，标 GENERATED + MOCK，并只返回被引用的真实证据")
  void generatesWithMockWhenEvidenceSufficient() {
    properties.setEnabled(true);
    properties.setAdapter("mock");
    when(retrievalService.retrieve(anyString())).thenReturn(evidenceWithoutDirectAnswer());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getCode()).isEqualTo(200);
    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.GENERATED);
    assertThat(response.getResultType()).isEqualTo(ResultType.NORMAL);
    assertThat(response.getModelMode()).isEqualTo("MOCK");
    assertThat(response.getAnswer()).contains("张三的职称是教授");
    assertThat(response.getEvidence()).hasSize(2);
    assertThat(response.getEvidence()).extracting(Evidence::getEvidenceId)
        .containsExactly("EV-G1", "EV-G2");
    assertThat(response.getMessage()).contains("MOCK");
  }

  @Test
  @DisplayName("模型超时：重试一次后仍失败 → 回退为知识库原文，绝不伪装成生成成功")
  void modelTimeoutFallsBackToLocalEvidence() {
    properties.setEnabled(true);
    modelClient = new MockModelClient(MockScenario.TIMEOUT);
    when(retrievalService.retrieve(anyString())).thenReturn(evidenceWithoutDirectAnswer());

    QaResponse response = service().ask(request(), USER);

    // M4：模型失败不再直接把用户挡回去，而是用已取得的真实证据原文回退。
    assertThat(response.getCode()).isEqualTo(200);
    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
    assertThat(response.getResultType()).isEqualTo(ResultType.FALLBACK);
    assertThat(response.isDegraded()).isTrue();
    assertThat(response.getAnswer()).startsWith(QaService.FALLBACK_PREFIX);
    assertThat(response.getAnswer()).contains("张三的职称是教授");
    // 关键：绝不能标成 GENERATED，也不能报告模型来源。
    assertThat(response.getAnswerMode()).isNotEqualTo(AnswerMode.GENERATED);
    assertThat(response.getModelMode()).isNull();
  }

  @Test
  @DisplayName("模型 429：重试一次仍失败 → 回退为知识库原文，不产生伪造答案")
  void rateLimitFallsBackToLocalEvidence() {
    properties.setEnabled(true);
    modelClient = new MockModelClient(MockScenario.RATE_LIMITED_429);
    when(retrievalService.retrieve(anyString())).thenReturn(evidenceWithoutDirectAnswer());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
    assertThat(response.isDegraded()).isTrue();
    assertThat(response.getModelMode()).isNull();
    assertThat(response.getAnswer()).contains("张三的职称是教授");
  }

  @Test
  @DisplayName("上游空响应：不返回空答案冒充成功，改为知识库原文回退")
  void emptyGenerationFallsBack() {
    properties.setEnabled(true);
    modelClient = new MockModelClient(MockScenario.EMPTY_RESPONSE);
    when(retrievalService.retrieve(anyString())).thenReturn(evidenceWithoutDirectAnswer());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
    assertThat(response.getAnswer()).isNotBlank().contains("张三的职称是教授");
    assertThat(response.getAnswerMode()).isNotEqualTo(AnswerMode.GENERATED);
  }

  @Test
  @DisplayName("伪造 Evidence ID：整条生成作废，回退答案中不得出现伪造来源")
  void forgedCitationIsRejected() {
    properties.setEnabled(true);
    modelClient = new MockModelClient(MockScenario.FORGED_EVIDENCE_ID);
    when(retrievalService.retrieve(anyString())).thenReturn(evidenceWithoutDirectAnswer());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
    assertThat(response.getModelMode()).isNull();
    // 伪造的 EV-FORGED-0001 绝不能出现在返回的证据或正文里。
    assertThat(response.getEvidence()).extracting(Evidence::getEvidenceId)
        .containsExactly("EV-G1", "EV-G2");
    assertThat(response.getAnswer()).doesNotContain(MockModelClient.FORGED_EVIDENCE_ID);
  }

  @Test
  @DisplayName("空生成结果：即使 success=true 也必须被拒绝，改为知识库原文回退")
  void blankAnswerIsRejected() {
    properties.setEnabled(true);
    modelClient = new MockModelClient() {
      @Override
      public ModelResult generate(com.example.springboot.model.ModelRequest request) {
        return ModelResult.success(ModelMode.MOCK, "   ", List.of("EV-G1"), 1L, 200);
      }
    };
    when(retrievalService.retrieve(anyString())).thenReturn(evidenceWithoutDirectAnswer());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
    assertThat(response.getAnswer()).isNotBlank().contains("张三的职称是教授");
    assertThat(response.getAnswerMode()).isNotEqualTo(AnswerMode.GENERATED);
  }

  @Test
  @DisplayName("模型异常抛出：不冒泡成 500，降级为知识库原文")
  void modelExceptionFallsBack() {
    properties.setEnabled(true);
    modelClient = new ModelClient() {
      @Override
      public ModelResult generate(com.example.springboot.model.ModelRequest request) {
        throw new IllegalStateException("upstream exploded");
      }
    };
    when(retrievalService.retrieve(anyString())).thenReturn(evidenceWithoutDirectAnswer());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getCode()).isEqualTo(200);
    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
    assertThat(response.isDegraded()).isTrue();
    // 异常信息不得出现在用户可见文案里。
    assertThat(response.getMessage()).doesNotContain("upstream exploded");
  }

  @Test
  @DisplayName("生成失败时仍返回真实证据，便于前端解释「有资料但没生成出来」")
  void failedGenerationStillReturnsRealEvidence() {
    properties.setEnabled(true);
    modelClient = new MockModelClient(MockScenario.SERVER_ERROR_5XX);
    when(retrievalService.retrieve(anyString())).thenReturn(evidenceWithoutDirectAnswer());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getEvidence()).extracting(Evidence::getEvidenceId)
        .containsExactly("EV-G1", "EV-G2");
    assertThat(response.getSources()).isNotEmpty();
  }

  @Test
  @DisplayName("生成成功时响应中不会出现未引用的证据")
  void unCitedEvidenceIsNotReturned() {
    properties.setEnabled(true);
    modelClient = new ModelClient() {
      @Override
      public ModelResult generate(com.example.springboot.model.ModelRequest request) {
        return ModelResult.success(ModelMode.MOCK, "张三的职称是教授", List.of("EV-G1"), 3L, 200);
      }
    };
    when(retrievalService.retrieve(anyString())).thenReturn(evidenceWithoutDirectAnswer());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getEvidence()).extracting(Evidence::getEvidenceId)
        .containsExactly("EV-G1");
    assertThat(response.getAnswer()).isEqualTo("张三的职称是教授");
  }

  @Test
  @DisplayName("模型不可用时不静默切换：标 DISABLED 降级作答，绝不用 Mock 顶替")
  void disabledResultIsNotTreatedAsMock() {
    properties.setEnabled(true);
    modelClient = new ModelClient() {
      @Override
      public ModelResult generate(com.example.springboot.model.ModelRequest request) {
        return ModelResult.failure(ModelMode.DISABLED, ModelErrorType.DISABLED, "未就绪", 0L, null);
      }
    };
    when(retrievalService.retrieve(anyString())).thenReturn(evidenceWithoutDirectAnswer());

    QaResponse response = service().ask(request(), USER);

    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_LLM_DISABLED);
    assertThat(response.getModelMode()).isEqualTo("DISABLED");
    // 降级作答：内容来自证据原文，且明确标记 degraded，不会被当成模型生成结果。
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
    assertThat(response.isDegraded()).isTrue();
    assertThat(response.getAnswer()).startsWith(QaService.FALLBACK_PREFIX);
    assertThat(response.getEvidence()).hasSize(2);
  }
}
