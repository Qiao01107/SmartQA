package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.EvidenceAssessment;
import com.example.springboot.dto.EvidenceDecision;
import com.example.springboot.dto.RetrievalResult;
import com.example.springboot.dto.RetrievalSource;
import com.example.springboot.dto.SourceStatus;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 证据门禁单测（先于实现编写）。
 *
 * <p>断言的是「给定一份检索结果，门禁必须给出的处理方式与理由」，不掺入数据库、图谱或模型行为。
 * 所有证据都由测试显式构造，来源 ID 也都是「本次检索结果里真实存在」的值，
 * 因此可以验证门禁不会凭空造 ID、不会把召回结果当成答案正确率。
 */
class EvidenceGateServiceTest {

  private final EvidenceGateService gate = new EvidenceGateService();

  private static Evidence evidence(String evidenceId, String sourceType, String sourceId,
      String content, Double score, String snapshot) {
    Evidence item = new Evidence();
    item.setEvidenceId(evidenceId);
    item.setSourceType(sourceType);
    item.setSourceId(sourceId);
    item.setContent(content);
    item.setScore(score);
    item.setRetrievalMethod("TEST");
    item.setRetrievedAt("2026-12-03T18:00:00+08:00");
    item.setSourceSnapshot(snapshot);
    return item;
  }

  private static Evidence faq(String evidenceId, String questionId, String content) {
    return evidence(evidenceId, RetrievalService.SOURCE_FAQ, questionId, content, 1.0d,
        "标准问法");
  }

  private static Evidence template(String evidenceId, String sourceId, String content, double score) {
    return evidence(evidenceId, RetrievalService.SOURCE_TEMPLATE, sourceId, content, score,
        "计算机_0.4#组成_0.3");
  }

  private static Evidence graph(String evidenceId, String sourceId, String content,
      String snapshot) {
    return evidence(evidenceId, RetrievalService.SOURCE_GRAPH, sourceId, content, null, snapshot);
  }

  private static RetrievalResult result(List<Evidence> evidence, String directAnswer,
      String answerSourceType, RetrievalSource... sources) {
    RetrievalResult result = new RetrievalResult();
    result.setEvidence(evidence);
    result.setDirectAnswer(directAnswer);
    result.setAnswerSourceType(answerSourceType);
    result.setSources(sources.length == 0
        ? List.of(RetrievalSource.empty(RetrievalService.SOURCE_FAQ, "无命中"))
        : List.of(sources));
    return result;
  }

  @Test
  @DisplayName("FAQ 精确命中：判为 DIRECT，且直接答案不依赖模型")
  void faqExactHitIsDirect() {
    RetrievalResult retrieved = result(
        List.of(faq("EV-1", "1", "计算机由硬件系统和软件系统组成")),
        "计算机由硬件系统和软件系统组成", RetrievalService.SOURCE_FAQ,
        new RetrievalSource(RetrievalService.SOURCE_FAQ, SourceStatus.OK, 1, "命中标准答案"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.DIRECT);
    assertThat(assessment.isSufficient()).isTrue();
    assertThat(assessment.getReason()).isEqualTo(EvidenceGateService.REASON_DIRECT_STANDARD_ANSWER);
    assertThat(assessment.getAcceptedEvidenceIds()).containsExactly("EV-1");
    assertThat(assessment.getEvidenceCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("模板命中（不再写直答）：单条模板证据即可生成，不因 2 条门槛退化成证据不足")
  void templateEvidenceAloneIsEnoughToGenerate() {
    RetrievalResult retrieved = result(
        List.of(template("EV-2", "11#a3f0", "由硬件和软件组成", 0.7d)),
        null, null,
        new RetrievalSource(RetrievalService.SOURCE_TEMPLATE, SourceStatus.OK, 1, "命中问题模板"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(retrieved.hasDirectAnswer()).isFalse();
    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.GENERATE);
    assertThat(assessment.isSufficient()).isTrue();
    assertThat(assessment.getReason()).isEqualTo(EvidenceGateService.REASON_SUFFICIENT_EVIDENCE);
    assertThat(assessment.getAcceptedEvidenceIds()).containsExactly("EV-2");
  }

  @Test
  @DisplayName("只有图谱证据且无直答：仍维持 2 条门槛（模板放宽不外溢到图谱）")
  void singleGraphEvidenceStillNeedsTwo() {
    RetrievalResult retrieved = result(
        List.of(graph("EV-2G", "bid:1|rel:5:x:0|bid:2", "张三的职称是教授", "(张三)-[职称]->(教授)")),
        null, null,
        new RetrievalSource(RetrievalService.SOURCE_GRAPH, SourceStatus.OK, 1, "命中图谱关系"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.INSUFFICIENT);
    assertThat(assessment.getReason()).isEqualTo(EvidenceGateService.REASON_NOT_ENOUGH_EVIDENCE);
  }

  @Test
  @DisplayName("图谱直接命中：必须保持 DIRECT，不得为增加模型调用而改成生成")
  void graphDirectHitStaysDirect() {
    RetrievalResult retrieved = result(
        List.of(graph("EV-3", "bid:1|rel:5:x:0|bid:2", "张三的职称是教授", "(张三)-[职称]->(教授)")),
        "张三的职称是教授", RetrievalService.SOURCE_GRAPH,
        new RetrievalSource(RetrievalService.SOURCE_GRAPH, SourceStatus.OK, 1, "命中图谱关系"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.DIRECT);
    assertThat(assessment.getReason()).isEqualTo(EvidenceGateService.REASON_DIRECT_GRAPH_EVIDENCE);
    assertThat(assessment.isSufficient()).isTrue();
  }

  @Test
  @DisplayName("无直接答案但证据充分（≥2 条真实证据）：判为 GENERATE 前置条件成立")
  void sufficientEvidenceWithoutDirectAnswerAllowsGeneration() {
    RetrievalResult retrieved = result(List.of(
        faq("EV-4", "7", "张三是我院在职教师"),
        graph("EV-5", "bid:1|rel:5:x:0|bid:2", "张三的职称是教授", "(张三)-[职称]->(教授)")),
        null, null,
        new RetrievalSource(RetrievalService.SOURCE_FAQ, SourceStatus.OK, 1, "命中"),
        new RetrievalSource(RetrievalService.SOURCE_GRAPH, SourceStatus.OK, 1, "命中"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.GENERATE);
    assertThat(assessment.isSufficient()).isTrue();
    assertThat(assessment.getReason()).isEqualTo(EvidenceGateService.REASON_SUFFICIENT_EVIDENCE);
    assertThat(assessment.getAcceptedEvidenceIds()).containsExactly("EV-4", "EV-5");
    assertThat(assessment.getRejectedEvidenceIds()).isEmpty();
  }

  @Test
  @DisplayName("只有 1 条证据且无直接答案：证据不充分（单一证据无法交叉校核生成结果）")
  void singleEvidenceIsNotSufficient() {
    RetrievalResult retrieved = result(
        List.of(graph("EV-6", "bid:1|rel:5:x:0|bid:2", "张三的职称是教授", "(张三)-[职称]->(教授)")),
        null, null,
        new RetrievalSource(RetrievalService.SOURCE_GRAPH, SourceStatus.OK, 1, "命中"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.INSUFFICIENT);
    assertThat(assessment.isSufficient()).isFalse();
    assertThat(assessment.getReason()).isEqualTo(EvidenceGateService.REASON_NOT_ENOUGH_EVIDENCE);
    assertThat(assessment.getAcceptedEvidenceIds()).containsExactly("EV-6");
  }

  @Test
  @DisplayName("空结果：判为 INSUFFICIENT，理由是无证据")
  void emptyResultIsInsufficient() {
    EvidenceAssessment assessment = gate.assess(result(List.of(), null, null));

    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.INSUFFICIENT);
    assertThat(assessment.isSufficient()).isFalse();
    assertThat(assessment.getReason()).isEqualTo(EvidenceGateService.REASON_NO_EVIDENCE);
    assertThat(assessment.getEvidenceCount()).isZero();
  }

  @Test
  @DisplayName("重复证据：按内容去重，只保留首次出现的那条")
  void duplicateEvidenceIsDeduplicated() {
    RetrievalResult retrieved = result(List.of(
        faq("EV-7", "7", "张三是我院在职教师"),
        faq("EV-8", "7", "  张三是我院在职教师  "),
        graph("EV-9", "bid:1|rel:5:x:0|bid:2", "张三的职称是教授", "(张三)-[职称]->(教授)")),
        null, null,
        new RetrievalSource(RetrievalService.SOURCE_FAQ, SourceStatus.OK, 2, "命中"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getAcceptedEvidenceIds()).containsExactly("EV-7", "EV-9");
    assertThat(assessment.getRejectedEvidenceIds()).containsExactly("EV-8");
    assertThat(assessment.getRejectionReasons().get("EV-8"))
        .isEqualTo(EvidenceGateService.REJECT_DUPLICATE_CONTENT);
  }

  @Test
  @DisplayName("证据数量超过上限：超出部分被拒绝，且拒绝原因可追溯")
  void evidenceOverLimitIsRejected() {
    List<Evidence> many = new ArrayList<>();
    for (int i = 1; i <= 9; i++) {
      many.add(graph("EV-" + i, "bid:1|rel:r" + i + "|bid:2", "张三的第" + i + "项信息",
          "(张三)-[关系" + i + "]->(值" + i + ")"));
    }
    RetrievalResult retrieved = result(many, null, null,
        new RetrievalSource(RetrievalService.SOURCE_GRAPH, SourceStatus.OK, 9, "命中"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getAcceptedEvidenceIds())
        .hasSize(EvidenceGateService.MAX_ACCEPTED_EVIDENCE);
    assertThat(assessment.getRejectedEvidenceIds()).hasSize(9
        - EvidenceGateService.MAX_ACCEPTED_EVIDENCE);
    assertThat(assessment.getRejectionReasons())
        .containsValue(EvidenceGateService.REJECT_EXCEEDS_LIMIT);
  }

  @Test
  @DisplayName("图谱召回分数为空：不得因此被拒绝（空分数不是低分）")
  void nullScoreEvidenceIsAccepted() {
    RetrievalResult retrieved = result(List.of(
        graph("EV-10", "bid:1|rel:5:x:0|bid:2", "张三的职称是教授", "(张三)-[职称]->(教授)"),
        faq("EV-11", "7", "张三是我院在职教师")),
        null, null,
        new RetrievalSource(RetrievalService.SOURCE_GRAPH, SourceStatus.OK, 1, "命中"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getAcceptedEvidenceIds()).containsExactly("EV-10", "EV-11");
    assertThat(assessment.getRejectionReasons()).isEmpty();
  }

  @Test
  @DisplayName("不同来源证据：保持检索层的排序，不按分数跨来源比较")
  void mixedSourceEvidenceKeepsRetrievalOrder() {
    RetrievalResult retrieved = result(List.of(
        faq("EV-12", "7", "张三是我院在职教师"),
        template("EV-13", "7#a3f0", "张三是我院教师", 0.8d),
        graph("EV-14", "bid:1|rel:5:x:0|bid:2", "张三的职称是教授", "(张三)-[职称]->(教授)")),
        null, null,
        new RetrievalSource(RetrievalService.SOURCE_FAQ, SourceStatus.OK, 1, "命中"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getAcceptedEvidenceIds())
        .containsExactly("EV-12", "EV-13", "EV-14");
  }

  @Test
  @DisplayName("相互矛盾证据：不得据此生成确定事实，判为 INSUFFICIENT")
  void conflictingEvidenceBlocksGeneration() {
    RetrievalResult retrieved = result(List.of(
        graph("EV-15", "bid:1|rel:5:x:0|bid:2", "张三的职称是教授", "(张三)-[职称]->(教授)"),
        graph("EV-16", "bid:1|rel:6:y:0|bid:3", "张三的职称是副教授", "(张三)-[职称]->(副教授)")),
        null, null,
        new RetrievalSource(RetrievalService.SOURCE_GRAPH, SourceStatus.OK, 2, "命中"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.isConflictDetected()).isTrue();
    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.INSUFFICIENT);
    assertThat(assessment.getReason()).isEqualTo(EvidenceGateService.REASON_CONFLICTING_EVIDENCE);
    assertThat(assessment.isSufficient()).isFalse();
  }

  @Test
  @DisplayName("已有直接答案时发现矛盾：仍按 DIRECT 返回，但如实标记矛盾（第二阶段行为不变）")
  void conflictDoesNotOverrideExistingDirectAnswer() {
    RetrievalResult retrieved = result(List.of(
        faq("EV-17", "7", "张三是我院在职教师"),
        graph("EV-18", "bid:1|rel:5:x:0|bid:2", "张三的职称是教授", "(张三)-[职称]->(教授)"),
        graph("EV-19", "bid:1|rel:6:y:0|bid:3", "张三的职称是副教授", "(张三)-[职称]->(副教授)")),
        "张三是我院在职教师", RetrievalService.SOURCE_FAQ,
        new RetrievalSource(RetrievalService.SOURCE_FAQ, SourceStatus.OK, 1, "命中标准答案"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.DIRECT);
    assertThat(assessment.isConflictDetected()).isTrue();
  }

  @Test
  @DisplayName("无证据 ID / 无来源 ID / 空内容：一律拒绝，且不会出现在 accepted 列表里")
  void malformedEvidenceIsRejected() {
    Evidence noId = faq(null, "7", "张三是我院在职教师");
    Evidence noSourceId = faq("EV-20", null, "张三是我院在职教师");
    Evidence blankContent = faq("EV-21", "8", "   ");
    RetrievalResult retrieved = result(List.of(noId, noSourceId, blankContent), null, null,
        new RetrievalSource(RetrievalService.SOURCE_FAQ, SourceStatus.OK, 3, "命中"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.INSUFFICIENT);
    assertThat(assessment.getAcceptedEvidenceIds()).isEmpty();
    assertThat(assessment.getRejectionReasons())
        .containsValue(EvidenceGateService.REJECT_INVALID_EVIDENCE_ID)
        .containsValue(EvidenceGateService.REJECT_INVALID_SOURCE_ID)
        .containsValue(EvidenceGateService.REJECT_EMPTY_CONTENT);
  }

  @Test
  @DisplayName("伪造来源类型或低于模板阈值：按规则拒绝，不把可疑证据交给模型")
  void unknownSourceAndLowTemplateScoreAreRejected() {
    Evidence unknown = evidence("EV-22", "VECTOR", "doc-1", "张三的职称是教授", null, null);
    Evidence lowTemplate = template("EV-23", "9#bbbb", "张三是我院教师", 0.3d);
    RetrievalResult retrieved = result(List.of(unknown, lowTemplate), null, null,
        new RetrievalSource(RetrievalService.SOURCE_TEMPLATE, SourceStatus.OK, 2, "命中"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getRejectedEvidenceIds()).containsExactly("EV-22", "EV-23");
    assertThat(assessment.getRejectionReasons().get("EV-22"))
        .isEqualTo(EvidenceGateService.REJECT_UNKNOWN_SOURCE);
    assertThat(assessment.getRejectionReasons().get("EV-23"))
        .isEqualTo(EvidenceGateService.REJECT_SCORE_BELOW_THRESHOLD);
  }

  @Test
  @DisplayName("全部来源失败：判为 SOURCE_FAILURE，不能表述成「知识库没有」")
  void allSourcesFailedIsSourceFailure() {
    RetrievalResult retrieved = result(List.of(), null, null,
        RetrievalSource.failed(RetrievalService.SOURCE_FAQ, "查询失败"),
        RetrievalSource.failed(RetrievalService.SOURCE_GRAPH, "图谱不可用"));

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.SOURCE_FAILURE);
    assertThat(assessment.isSufficient()).isFalse();
    assertThat(assessment.getReason()).isEqualTo(EvidenceGateService.REASON_SOURCE_FAILURE);
  }

  @Test
  @DisplayName("检索结果为 null：按无证据处理，不抛异常")
  void nullRetrievalResultIsNoEvidence() {
    EvidenceAssessment assessment = gate.assess(null);

    assertThat(assessment.getDecision()).isEqualTo(EvidenceDecision.INSUFFICIENT);
    assertThat(assessment.getReason()).isEqualTo(EvidenceGateService.REASON_NO_EVIDENCE);
  }

  @Test
  @DisplayName("acceptedEvidenceIds 必须是本次检索结果里真实存在的 ID")
  void acceptedIdsAlwaysComeFromRetrievalResult() {
    RetrievalResult retrieved = result(List.of(
        faq("EV-24", "7", "张三是我院在职教师"),
        graph("EV-25", "bid:1|rel:5:x:0|bid:2", "张三的职称是教授", "(张三)-[职称]->(教授)")),
        null, null,
        new RetrievalSource(RetrievalService.SOURCE_FAQ, SourceStatus.OK, 1, "命中"));

    List<String> retrievalIds = retrieved.getEvidence().stream()
        .map(Evidence::getEvidenceId).toList();

    EvidenceAssessment assessment = gate.assess(retrieved);

    assertThat(retrievalIds).containsAll(assessment.getAcceptedEvidenceIds());
  }
}
