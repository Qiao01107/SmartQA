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
import com.example.springboot.model.ConversationMessage;
import com.example.springboot.model.MockModelClient;
import com.example.springboot.model.MockScenario;
import com.example.springboot.model.ModelClient;
import com.example.springboot.model.ModelProperties;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 整体问答链路分支回归（M7）。
 *
 * <p>目的不是新增行为，而是把需求书第三节列出的 8 条路径逐一钉死成可执行断言，
 * 防止后续阶段（尤其是接入真实模型时）悄悄改变已经验收的分支语义。
 *
 * <p>分支互斥且顺序固定：DIRECT（FAQ / 模板 / 图谱）→ 来源故障 → 生成 → 证据不足。
 * 任何「本该直答却调用了模型」「本该拒答却生成了」的改动都会让这里的用例失败。
 */
class QaChainBranchRegressionTest {

  private static final String USER = "13800000000";
  // 通用知识问题：身份护栏会拦截「姓名 + 职称」类问题，本测试关注编排分支，故避开人名。
  private static final String QUESTION = "软件工程包含哪些课程";

  private final RetrievalService retrievalService = mock(RetrievalService.class);
  private final ModelProperties properties = new ModelProperties();
  private final GeneratedAnswerValidator validator = new GeneratedAnswerValidator();
  private final EvidenceGateService gate = new EvidenceGateService();

  private QaService service(ModelClient client) {
    return new QaService(retrievalService, gate, client, properties, validator,
        new ReliabilityService(mock(com.example.springboot.dao.ModelCallEventMapper.class)));
  }

  private static QaRequest request() {
    return new QaRequest(QUESTION, "req-chain-1", false, null);
  }

  private static Evidence evidence(String id, String type, String content, String snapshot) {
    Evidence item = new Evidence();
    item.setEvidenceId(id);
    item.setSourceType(type);
    item.setSourceId("bid:1|rel:5:x:0|bid:2");
    item.setContent(content);
    item.setRetrievalMethod("TEST");
    item.setRetrievedAt("2026-12-04T10:00:00+08:00");
    item.setSourceSnapshot(snapshot);
    return item;
  }

  private static RetrievalResult direct(String sourceType, String answer) {
    RetrievalResult result = new RetrievalResult();
    result.setEvidence(List.of(evidence("EV-D1", sourceType, answer,
        RetrievalService.SOURCE_GRAPH.equals(sourceType) ? "(张三)-[职称]->(教授)" : null)));
    result.setDirectAnswer(answer);
    result.setAnswerSourceType(sourceType);
    result.setSources(List.of(new RetrievalSource(sourceType, SourceStatus.OK, 1, "命中")));
    return result;
  }

  private static RetrievalResult generatable() {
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

  private static RetrievalResult nothing() {
    RetrievalResult result = new RetrievalResult();
    result.setSources(List.of(
        RetrievalSource.empty(RetrievalService.SOURCE_FAQ, "无精确匹配"),
        RetrievalSource.empty(RetrievalService.SOURCE_TEMPLATE, "无模板命中"),
        RetrievalSource.empty(RetrievalService.SOURCE_GRAPH, "无图谱命中")));
    return result;
  }

  @Test
  @DisplayName("1. FAQ 直接回答：走 DIRECT，不调用模型")
  void faqDirect() {
    properties.setEnabled(true);
    ModelClient probe = mock(ModelClient.class);
    when(retrievalService.retrieve(anyString()))
        .thenReturn(direct(RetrievalService.SOURCE_FAQ, "软件工程是一门研究软件开发的学科"));

    QaResponse response = service(probe).ask(request(), USER);

    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.DIRECT);
    assertThat(response.getResultType()).isEqualTo(ResultType.DIRECT);
    assertThat(response.getAnswer()).isEqualTo("软件工程是一门研究软件开发的学科");
    assertThat(response.getEvidence()).hasSize(1);
    verify(probe, never()).generate(any());
  }

  @Test
  @DisplayName("2. 模板直接回答：走 DIRECT，不调用模型")
  void templateDirect() {
    properties.setEnabled(true);
    ModelClient probe = mock(ModelClient.class);
    when(retrievalService.retrieve(anyString()))
        .thenReturn(direct(RetrievalService.SOURCE_TEMPLATE, "根据模板生成的固定答案"));

    QaResponse response = service(probe).ask(request(), USER);

    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.DIRECT);
    assertThat(response.getAnswer()).isEqualTo("根据模板生成的固定答案");
    verify(probe, never()).generate(any());
  }

  @Test
  @DisplayName("3. 图谱直接回答：走 DIRECT，不调用模型")
  void graphDirect() {
    properties.setEnabled(true);
    ModelClient probe = mock(ModelClient.class);
    when(retrievalService.retrieve(anyString()))
        .thenReturn(direct(RetrievalService.SOURCE_GRAPH, "张三的职称是教授"));

    QaResponse response = service(probe).ask(request(), USER);

    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.DIRECT);
    assertThat(response.getAnswer()).isEqualTo("张三的职称是教授");
    verify(probe, never()).generate(any());
  }

  @Test
  @DisplayName("9. 图谱登记过的人名：按图谱事实作答，不做「姓名即拒答」的特殊分支")
  void personFactAnsweredLikeAnyOtherFact() {
    properties.setEnabled(true);
    ModelClient probe = mock(ModelClient.class);
    when(retrievalService.retrieve(anyString()))
        .thenReturn(direct(RetrievalService.SOURCE_GRAPH, "张三的职称是教授"));

    QaResponse response = service(probe).ask(request(), USER);

    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.DIRECT);
    assertThat(response.getResultType()).isEqualTo(ResultType.DIRECT);
    assertThat(response.getAnswer()).isEqualTo("张三的职称是教授");
    verify(probe, never()).generate(any());
  }

  @Test
  @DisplayName("10. 证据不足：兜底说明知识库已收录的方面与可问示例，而不是一句「没有依据」")
  void insufficientExplainsWhatIsCovered() {
    RetrievalResult empty = nothing();
    empty.setAskedFacet("特点");
    empty.setResolvedEntity("软件工程");
    empty.setAvailableFacets(List.of("概念", "所属"));
    empty.setExampleQuestions(List.of("软件工程的概念是什么", "软件工程的所属是什么"));
    when(retrievalService.retrieve(anyString())).thenReturn(empty);

    QaResponse response = service(mock(ModelClient.class)).ask(request(), USER);

    assertThat(response.getStatus()).isEqualTo(QaStatus.INSUFFICIENT);
    assertThat(response.getResultType()).isEqualTo(ResultType.INSUFFICIENT);
    assertThat(response.getAnswer())
        .contains("软件工程")
        .contains("概念")
        .contains("特点")
        .contains("软件工程的概念是什么");
    assertThat(response.getMessage()).contains("暂未收录「特点」");
  }

  @Test
  @DisplayName("4. 证据充分：生成回答，且返回的证据必须是模型真实引用到的")
  void generateWithSufficientEvidence() {
    properties.setEnabled(true);
    when(retrievalService.retrieve(anyString())).thenReturn(generatable());

    QaResponse response = service(new MockModelClient(MockScenario.NORMAL)).ask(request(), USER);

    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.GENERATED);
    assertThat(response.getResultType()).isEqualTo(ResultType.NORMAL);
    assertThat(response.getEvidence()).extracting(Evidence::getEvidenceId)
        .containsExactlyInAnyOrder("EV-G1", "EV-G2");
    assertThat(response.getModelMode()).isEqualTo("MOCK");
  }

  @Test
  @DisplayName("5. 证据不足：拒答，且一次都不调用模型")
  void insufficientRejects() {
    properties.setEnabled(true);
    ModelClient probe = mock(ModelClient.class);
    when(retrievalService.retrieve(anyString())).thenReturn(nothing());

    QaResponse response = service(probe).ask(request(), USER);

    assertThat(response.getStatus()).isEqualTo(QaStatus.INSUFFICIENT);
    assertThat(response.getResultType()).isEqualTo(ResultType.INSUFFICIENT);
    assertThat(response.getAnswerMode()).isNull();
    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_INSUFFICIENT_EVIDENCE);
    verify(probe, never()).generate(any());
  }

  @Test
  @DisplayName("6. 模型不可用：回退为知识库原文，标记降级，绝不冒充生成成功")
  void modelUnavailableFallsBack() {
    properties.setEnabled(true);
    when(retrievalService.retrieve(anyString())).thenReturn(generatable());

    QaResponse response = service(new MockModelClient(MockScenario.SERVER_ERROR_5XX))
        .ask(request(), USER);

    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
    assertThat(response.getResultType()).isEqualTo(ResultType.FALLBACK);
    assertThat(response.isDegraded()).isTrue();
    assertThat(response.getAnswer()).startsWith(QaService.FALLBACK_PREFIX);
    assertThat(response.getAnswer()).contains("张三的职称是教授");
  }

  @Test
  @DisplayName("7. 模型伪造引用：整条结果被拒，伪造 ID 不会出现在响应里")
  void forgedCitationIsRejected() {
    properties.setEnabled(true);
    when(retrievalService.retrieve(anyString())).thenReturn(generatable());

    QaResponse response = service(new MockModelClient(MockScenario.FORGED_EVIDENCE_ID))
        .ask(request(), USER);

    assertThat(response.getAnswerMode()).isNotEqualTo(AnswerMode.GENERATED);
    assertThat(response.getEvidence()).extracting(Evidence::getEvidenceId)
        .doesNotContain(MockModelClient.FORGED_EVIDENCE_ID);
    // 有真实证据时回退为原文，而不是把伪造引用的文本返回。
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
  }

  @Test
  @DisplayName("8. 历史与本轮证据冲突：以本轮真实证据为准")
  void evidenceBeatsConflictingHistory() {
    properties.setEnabled(true);
    when(retrievalService.retrieve(anyString())).thenReturn(generatable());
    List<ConversationMessage> conflictingHistory = List.of(
        ConversationMessage.user("张三的职称是什么"),
        ConversationMessage.assistant("张三的职称是副教授"));

    QaResponse response = service(new MockModelClient(MockScenario.NORMAL))
        .ask(request(), USER, conflictingHistory);

    assertThat(response.getAnswer()).contains("教授").doesNotContain("副教授");
    assertThat(response.getEvidence()).extracting(Evidence::getEvidenceId)
        .containsExactlyInAnyOrder("EV-G1", "EV-G2");
  }
}
