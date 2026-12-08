package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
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
import com.example.springboot.dto.RetrievalResult;
import com.example.springboot.dto.RetrievalSource;
import com.example.springboot.dto.SourceStatus;
import com.example.springboot.model.ConversationMessage;
import com.example.springboot.model.MockModelClient;
import com.example.springboot.model.MockScenario;
import com.example.springboot.model.ModelClient;
import com.example.springboot.model.ModelProperties;
import com.example.springboot.model.ModelRequest;
import com.example.springboot.model.ModelResult;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 多轮上下文进入模型链路的单元测试（M6）。
 *
 * <p>只回答三个问题，且都用确定性断言：
 * <ol>
 *   <li>历史有没有被真正传给模型，形态是否正确（角色化、带上限说明、只含本轮证据 ID）；</li>
 *   <li>历史会不会污染「能不能回答」——没有证据时模型一次都不能被调用；</li>
 *   <li>历史会不会被当成知识——复述历史、或历史与本轮证据冲突时，输出必须以本轮证据为准。</li>
 * </ol>
 *
 * <p>全程使用 Mock 模型与内存构造的检索结果，不发起任何真实网络请求。
 */
class QaServiceHistoryTest {

  private static final String USER = "13800000000";
  // 注意：这里刻意不使用「张三的职称」这类个人身份问题——知识库范围收敛后，
  // 身份类问题会在 DIRECT/生成之前被拒答，本测试关注的是「历史如何进入模型请求」，
  // 因此改用通用知识问题（不含姓氏人名），避免与身份护栏的语义冲突。
  private static final String QUESTION = "软件工程包含哪些课程";

  private final RetrievalService retrievalService = mock(RetrievalService.class);
  private final ModelProperties properties = new ModelProperties();
  private final GeneratedAnswerValidator validator = new GeneratedAnswerValidator();
  private final EvidenceGateService gate = new EvidenceGateService();

  /** 记录每次调用入参的客户端，便于断言「模型到底看到了什么」。 */
  private static final class RecordingClient implements ModelClient {

    private final ModelClient delegate;
    private final List<ModelRequest> requests = new ArrayList<>();

    private RecordingClient(ModelClient delegate) {
      this.delegate = delegate;
    }

    @Override
    public ModelResult generate(ModelRequest request) {
      requests.add(request);
      return delegate.generate(request);
    }
  }

  private QaService service(ModelClient client) {
    return new QaService(retrievalService, gate, client, properties, validator,
        new ReliabilityService(mock(com.example.springboot.dao.ModelCallEventMapper.class)));
  }

  private static QaRequest request() {
    return new QaRequest(QUESTION, "req-hist-1", false, null);
  }

  private static Evidence evidence(String id, String content, String snapshot) {
    Evidence item = new Evidence();
    item.setEvidenceId(id);
    item.setSourceType(RetrievalService.SOURCE_GRAPH);
    item.setSourceId("bid:1|rel:5:x:0|bid:2");
    item.setContent(content);
    item.setRetrievalMethod("TEST");
    item.setRetrievedAt("2026-12-04T10:00:00+08:00");
    item.setSourceSnapshot(snapshot);
    return item;
  }

  /** 两条真实证据、没有可直接使用的完整答案 → 走生成分支。 */
  private static RetrievalResult generatableEvidence() {
    RetrievalResult result = new RetrievalResult();
    result.setEvidence(List.of(
        evidence("EV-G1", "张三的职称是教授", "(张三)-[职称]->(教授)"),
        evidence("EV-G2", "张三所属的学院是计算机学院", "(张三)-[所属]->(计算机学院)")));
    result.setSources(List.of(
        RetrievalSource.empty(RetrievalService.SOURCE_FAQ, "无精确匹配"),
        RetrievalSource.empty(RetrievalService.SOURCE_TEMPLATE, "无模板命中"),
        new RetrievalSource(RetrievalService.SOURCE_GRAPH, SourceStatus.OK, 2, "命中图谱关系")));
    return result;
  }

  private static RetrievalResult noEvidence() {
    RetrievalResult result = new RetrievalResult();
    result.setSources(List.of(
        RetrievalSource.empty(RetrievalService.SOURCE_FAQ, "无精确匹配"),
        RetrievalSource.empty(RetrievalService.SOURCE_TEMPLATE, "无模板命中"),
        RetrievalSource.empty(RetrievalService.SOURCE_GRAPH, "无图谱命中")));
    return result;
  }

  /** 模拟两轮历史：先问「张三是谁」，再问「他的职称」。 */
  private static List<ConversationMessage> twoTurns() {
    return List.of(
        ConversationMessage.user("张三是谁"),
        ConversationMessage.assistant("张三是计算机学院的老师"),
        ConversationMessage.user("他的职称是什么"),
        ConversationMessage.assistant("教授"));
  }

  @Test
  @DisplayName("历史确实进入请求：角色化消息 + 历史约束指令 + 允许引用集合只含本轮证据")
  void historyReachesModelWithCorrectShape() {
    properties.setEnabled(true);
    RecordingClient client = new RecordingClient(new MockModelClient(MockScenario.NORMAL));
    when(retrievalService.retrieve(anyString())).thenReturn(generatableEvidence());

    QaResponse response = service(client).ask(request(), USER, twoTurns());

    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.GENERATED);
    assertThat(client.requests).hasSize(1);

    ModelRequest captured = client.requests.get(0);
    assertThat(captured.getHistory()).hasSize(4);
    assertThat(captured.getHistory().get(0).getContent()).isEqualTo("张三是谁");
    assertThat(captured.getHistory().get(3).getContent()).isEqualTo("教授");
    // 系统指令必须声明「历史不是知识来源、冲突以证据为准」。
    assertThat(captured.getSystemInstruction())
        .contains(QaService.SYSTEM_INSTRUCTION)
        .contains(QaService.HISTORY_INSTRUCTION);
    // 允许引用的只有本轮证据：历史里的任何编号都不可能合法。
    assertThat(captured.getAllowedEvidenceIds()).containsExactly("EV-G1", "EV-G2");
  }

  @Test
  @DisplayName("无历史时提示词与单轮版本逐字一致（旧接口行为不变）")
  void noHistoryKeepsSingleTurnPrompt() {
    properties.setEnabled(true);
    RecordingClient client = new RecordingClient(new MockModelClient(MockScenario.NORMAL));
    when(retrievalService.retrieve(anyString())).thenReturn(generatableEvidence());

    service(client).ask(request(), USER);

    ModelRequest captured = client.requests.get(0);
    assertThat(captured.hasHistory()).isFalse();
    assertThat(captured.getSystemInstruction()).isEqualTo(QaService.SYSTEM_INSTRUCTION);
  }

  @Test
  @DisplayName("无证据时即使有历史也不调用模型：历史不能替代本轮检索")
  void noEvidenceNeverCallsModelEvenWithHistory() {
    properties.setEnabled(true);
    ModelClient probe = mock(ModelClient.class);
    when(retrievalService.retrieve(anyString())).thenReturn(noEvidence());

    QaResponse response = service(probe).ask(request(), USER, twoTurns());

    assertThat(response.getStatus()).isEqualTo(QaStatus.INSUFFICIENT);
    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_INSUFFICIENT_EVIDENCE);
    verify(probe, never()).generate(org.mockito.ArgumentMatchers.any());
  }

  @Test
  @DisplayName("模型复述历史并引用历史编号：结果被拒绝，降级为知识库原文")
  void historyCannotBecomeKnowledge() {
    properties.setEnabled(true);
    RecordingClient client = new RecordingClient(
        new MockModelClient(MockScenario.HISTORY_AS_KNOWLEDGE));
    when(retrievalService.retrieve(anyString())).thenReturn(generatableEvidence());

    QaResponse response = service(client).ask(request(), USER, twoTurns());

    // 关键断言：绝不能是 SUCCESS + GENERATED。
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
    assertThat(response.isDegraded()).isTrue();
    assertThat(response.getAnswer()).startsWith(QaService.FALLBACK_PREFIX);
    // 回退正文只来自本轮证据，不含历史里的「张三是计算机学院的老师」这种未经本轮核实的话。
    assertThat(response.getAnswer()).contains("张三的职称是教授");
    assertThat(response.getAnswer()).doesNotContain("计算机学院的老师");
    // 模型确实引用了历史编号，说明这次拒绝不是「恰好没引用」。
    assertThat(client.requests.get(0).isAllowed(MockModelClient.HISTORY_SOURCE_ID)).isFalse();
  }

  @Test
  @DisplayName("历史与本轮证据冲突：回答以本轮证据为准，不采信历史结论")
  void evidenceWinsOverConflictingHistory() {
    properties.setEnabled(true);
    RecordingClient client = new RecordingClient(new MockModelClient(MockScenario.NORMAL));
    when(retrievalService.retrieve(anyString())).thenReturn(generatableEvidence());
    List<ConversationMessage> conflicting = List.of(
        ConversationMessage.user("张三的职称是什么"),
        ConversationMessage.assistant("张三的职称是副教授"));

    QaResponse response = service(client).ask(request(), USER, conflicting);

    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswer()).contains("教授").doesNotContain("副教授");
    // 返回的证据也只能是本轮证据。
    assertThat(response.getEvidence()).extracting(Evidence::getEvidenceId)
        .containsExactlyInAnyOrder("EV-G1", "EV-G2");
  }
}
