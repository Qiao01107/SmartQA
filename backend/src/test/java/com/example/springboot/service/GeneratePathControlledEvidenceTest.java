package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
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
import com.example.springboot.model.ModelMode;
import com.example.springboot.model.ModelProperties;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * GENERATE 分支的受控证据验证（M1 要求）。
 *
 * <p><b>为什么要用受控证据</b>：当前三个知识源（FAQ / 模板 / 图谱）一旦命中就会产出完整直答，
 * 因此在真实库上「有证据但没有完整答案」这一形态不会自然出现。为了验证生成链路本身，
 * 这里构造<b>来源真实、但没有完整直接答案</b>的证据：
 * <ul>
 *   <li>两条证据的 {@code sourceId} 分别指向真实 FAQ 记录（question.id=1、2），
 *       {@code content} 就是这两条记录的真实答案；</li>
 *   <li>用户问题问的是「两件事的组合」，任何单条记录都不能完整回答，因此不设 {@code directAnswer}；</li>
 *   <li>证据条数 2 达到门禁的 {@code MIN_ACCEPTED_EVIDENCE}，门禁判定 GENERATE。</li>
 * </ul>
 *
 * <p><b>没有做的事</b>：没有降低门禁阈值、没有伪造知识、没有把 DIRECT 改成 GENERATE。
 * 本用例只证明「当真实证据存在但无完整直答时，生成链路能产出可核验的回答」。
 */
@ExtendWith(MockitoExtension.class)
class GeneratePathControlledEvidenceTest {

  private static final String USER = "13800000000";

  /** 组合问题：单条 FAQ 都无法完整回答。 */
  private static final String QUESTION = "计算机的组成和软件工程的定义分别是什么";

  @Mock
  private RetrievalService retrievalService;

  private final ModelProperties properties = new ModelProperties();
  private final GeneratedAnswerValidator validator = new GeneratedAnswerValidator();
  private final EvidenceGateService gate = new EvidenceGateService();

  private QaService service() {
    return new QaService(retrievalService, gate, new MockModelClient(), properties, validator,
        new ReliabilityService(org.mockito.Mockito.mock(
            com.example.springboot.dao.ModelCallEventMapper.class)));
  }

  /** 两条真实 FAQ 证据（sourceId=1、2），但没有完整直答。 */
  private static RetrievalResult controlledEvidence() {
    RetrievalResult result = new RetrievalResult();
    result.setEvidence(List.of(
        faqEvidence("EV-FAQ-1", "1", "计算机由硬件系统和软件系统组成", "计算机由什么组成"),
        faqEvidence("EV-FAQ-2", "2",
            "软件工程是一门研究用工程化方法构建和维护有效、实用和高质量软件的学科",
            "什么是软件工程")));
    result.setSources(List.of(
        new RetrievalSource(RetrievalService.SOURCE_FAQ, SourceStatus.OK, 2, "命中两条标准问题"),
        RetrievalSource.empty(RetrievalService.SOURCE_TEMPLATE, "无模板命中"),
        RetrievalSource.empty(RetrievalService.SOURCE_GRAPH, "无图谱命中")));
    // 刻意不设置 directAnswer：本轮没有能完整回答该组合问题的单条知识。
    return result;
  }

  private static Evidence faqEvidence(String evidenceId, String sourceId, String content,
      String question) {
    Evidence item = new Evidence();
    item.setEvidenceId(evidenceId);
    item.setSourceType(RetrievalService.SOURCE_FAQ);
    item.setSourceId(sourceId);
    item.setContent(content);
    item.setScore(1.0d);
    item.setRetrievalMethod("MYSQL_FAQ_EXACT");
    item.setRetrievedAt("2026-12-03T18:00:00+08:00");
    item.setSourceSnapshot(question);
    return item;
  }

  @Test
  @DisplayName("受控真实证据 + 无完整直答 → GENERATE，回答只引用这两条真实证据")
  void generateUsesOnlyRealEvidence() {
    properties.setEnabled(true);
    properties.setAdapter("mock");
    when(retrievalService.retrieve(anyString())).thenReturn(controlledEvidence());

    QaResponse response = service().ask(
        new QaRequest(QUESTION, "req-controlled-1", false, null), USER);

    assertThat(response.getCode()).isEqualTo(200);
    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.GENERATED);
    assertThat(response.getResultType()).isEqualTo(ResultType.NORMAL);
    // 必须如实标注来源是 Mock，不能报告为真实模型调用。
    assertThat(response.getModelMode()).isEqualTo(ModelMode.MOCK.name());
    assertThat(response.getMessage()).contains("MOCK");
    assertThat(response.getAnswer()).contains("硬件系统").contains("软件工程");
    // 只返回被模型实际引用、且确实存在于本轮检索中的证据。
    assertThat(response.getEvidence()).extracting(Evidence::getSourceId)
        .containsExactly("1", "2");
    assertThat(response.getErrorCode()).isNull();
  }

  @Test
  @DisplayName("同一受控证据在模型关闭时标 LLM_DISABLED 并降级作答，而不是伪装成知识不足")
  void controlledEvidenceWithoutModelIsLlmDisabled() {
    properties.setEnabled(false);
    when(retrievalService.retrieve(anyString())).thenReturn(controlledEvidence());

    QaResponse response = service().ask(
        new QaRequest(QUESTION, "req-controlled-2", false, null), USER);

    assertThat(response.getErrorCode()).isEqualTo(QaService.ERROR_LLM_DISABLED);
    // 答案照样给出，但明确是降级结果：标 FALLBACK + degraded，正文是证据原文。
    assertThat(response.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(response.getAnswerMode()).isEqualTo(AnswerMode.FALLBACK);
    assertThat(response.getResultType()).isEqualTo(ResultType.FALLBACK);
    assertThat(response.isDegraded()).isTrue();
    assertThat(response.getAnswer()).startsWith(QaService.FALLBACK_PREFIX);
    assertThat(response.getAnswer()).contains("硬件系统");
    // 证据仍然返回给调用方，便于确认「不是没有知识，而是不能生成」。
    assertThat(response.getEvidence()).hasSize(2);
  }
}
