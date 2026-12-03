package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.GenerationAudit;
import com.example.springboot.model.ModelErrorType;
import com.example.springboot.model.ModelMode;
import com.example.springboot.model.ModelResult;
import com.example.springboot.model.ModelRequest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 生成结果校验单测：逐条固化「什么样的模型输出必须被拒绝」。
 *
 * <p>这些断言同时说明了本阶段的能力边界：拒绝规则都是词面与结构层面的，
 * 不是语义蕴含判定，因此「通过校验」只等于「没有明显的伪造与错引」。
 */
class GeneratedAnswerValidatorTest {

  private final GeneratedAnswerValidator validator = new GeneratedAnswerValidator();

  private static Evidence evidence(String id, String content) {
    Evidence item = new Evidence();
    item.setEvidenceId(id);
    item.setSourceType("GRAPH");
    item.setSourceId("bid:1|rel:5:x:0|bid:2");
    item.setContent(content);
    item.setRetrievalMethod("TEST");
    return item;
  }

  private static ModelRequest request(Evidence... evidence) {
    List<Evidence> list = List.of(evidence);
    Set<String> allowed = list.stream().map(Evidence::getEvidenceId)
        .collect(java.util.stream.Collectors.toSet());
    return new ModelRequest("req-1", "张三的职称是什么", "只依据证据回答", list, allowed, 2000L);
  }

  @Test
  @DisplayName("正常结果：回答基于引用证据，通过校验")
  void validResultPasses() {
    ModelRequest request = request(evidence("EV-1", "张三的职称是教授"));
    ModelResult result = ModelResult.success(ModelMode.MOCK, "张三的职称是教授。", List.of("EV-1"),
        5L, 200);

    assertThat(validator.audit(result, request).isValid()).isTrue();
    assertThat(validator.audit(result, request).getErrorCode()).isEqualTo(GenerationAudit.PASSED);
  }

  @Test
  @DisplayName("结果为 null：拒绝")
  void nullResultRejected() {
    GenerationAudit audit = validator.audit(null, request(evidence("EV-1", "张三的职称是教授")));

    assertThat(audit.isValid()).isFalse();
    assertThat(audit.getErrorCode()).isEqualTo(GenerationAudit.MODEL_CALL_FAILED);
  }

  @Test
  @DisplayName("模型自称失败：拒绝（不允许失败被包装成成功）")
  void unsuccessfulResultRejected() {
    ModelResult result = ModelResult.failure(ModelMode.MOCK, ModelErrorType.TIMEOUT, "timeout",
        10L, null);

    GenerationAudit audit = validator.audit(result, request(evidence("EV-1", "张三的职称是教授")));

    assertThat(audit.isValid()).isFalse();
    assertThat(audit.getErrorCode()).isEqualTo(GenerationAudit.MODEL_CALL_FAILED);
    assertThat(audit.getMessage()).contains("TIMEOUT");
  }

  @Test
  @DisplayName("success=true 但 modelMode=DISABLED：结构自相矛盾，拒绝")
  void disabledModeWithSuccessRejected() {
    ModelResult result = ModelResult.success(ModelMode.DISABLED, "张三的职称是教授",
        List.of("EV-1"), 1L, 200);

    GenerationAudit audit = validator.audit(result, request(evidence("EV-1", "张三的职称是教授")));

    assertThat(audit.getErrorCode()).isEqualTo(GenerationAudit.MODEL_MODE_INVALID);
  }

  @Test
  @DisplayName("空答案：拒绝")
  void blankAnswerRejected() {
    ModelResult result = ModelResult.success(ModelMode.MOCK, "   ", List.of("EV-1"), 1L, 200);

    GenerationAudit audit = validator.audit(result, request(evidence("EV-1", "张三的职称是教授")));

    assertThat(audit.getErrorCode()).isEqualTo(GenerationAudit.EMPTY_ANSWER);
  }

  @Test
  @DisplayName("超长答案：拒绝")
  void tooLongAnswerRejected() {
    ModelResult result = ModelResult.success(ModelMode.MOCK, "张".repeat(1001), List.of("EV-1"), 1L,
        200);

    GenerationAudit audit = validator.audit(result, request(evidence("EV-1", "张三的职称是教授")));

    assertThat(audit.getErrorCode()).isEqualTo(GenerationAudit.ANSWER_TOO_LONG);
  }

  @Test
  @DisplayName("没有任何引用：拒绝")
  void noCitationRejected() {
    ModelResult result = ModelResult.success(ModelMode.MOCK, "张三的职称是教授", List.of(), 1L, 200);

    GenerationAudit audit = validator.audit(result, request(evidence("EV-1", "张三的职称是教授")));

    assertThat(audit.getErrorCode()).isEqualTo(GenerationAudit.NO_CITATION);
  }

  @Test
  @DisplayName("伪造引用 ID：拒绝整条生成（不裁剪继续返回）")
  void forgedCitationRejected() {
    ModelResult result = ModelResult.success(ModelMode.MOCK, "张三的职称是教授",
        List.of("EV-1", "EV-FAKE"), 1L, 200);

    GenerationAudit audit = validator.audit(result, request(evidence("EV-1", "张三的职称是教授")));

    assertThat(audit.isValid()).isFalse();
    assertThat(audit.getErrorCode()).isEqualTo(GenerationAudit.FORGED_CITATION);
    assertThat(audit.getMessage()).contains("EV-FAKE");
  }

  @Test
  @DisplayName("引用了未被使用的证据：拒绝（挂着来源却不是它支撑的内容）")
  void unusedCitationRejected() {
    ModelRequest request = request(
        evidence("EV-1", "张三的职称是教授"),
        evidence("EV-2", "李四的职称是副教授"));
    ModelResult result = ModelResult.success(ModelMode.MOCK, "张三的职称是教授",
        List.of("EV-1", "EV-2"), 1L, 200);

    GenerationAudit audit = validator.audit(result, request);

    assertThat(audit.getErrorCode()).isEqualTo(GenerationAudit.UNUSED_CITATION);
  }

  @Test
  @DisplayName("篇幅远超引用证据可支撑范围：判为疑似无依据扩展")
  void ungroundedExpansionRejected() {
    ModelRequest request = request(evidence("EV-1", "张三的职称是教授"));
    String filler = "此外该教师还承担多项国家级科研项目和多门课程的教学工作并多次获奖".repeat(6);
    ModelResult result = ModelResult.success(ModelMode.MOCK, "张三的职称是教授。" + filler,
        List.of("EV-1"), 1L, 200);

    GenerationAudit audit = validator.audit(result, request);

    assertThat(audit.getErrorCode()).isEqualTo(GenerationAudit.UNGROUNDED_EXPANSION);
  }

  @Test
  @DisplayName("重复引用自动去重，不影响通过")
  void duplicateCitationsAreDeduplicated() {
    ModelResult result = ModelResult.success(ModelMode.MOCK, "张三的职称是教授",
        List.of("EV-1", "EV-1"), 1L, 200);

    GenerationAudit audit = validator.audit(result, request(evidence("EV-1", "张三的职称是教授")));

    assertThat(audit.isValid()).isTrue();
  }

  @Test
  @DisplayName("缺少请求上下文：拒绝，不尝试猜测允许列表")
  void nullRequestRejected() {
    ModelResult result = ModelResult.success(ModelMode.MOCK, "张三的职称是教授", List.of("EV-1"),
        1L, 200);

    assertThat(validator.audit(result, null).getErrorCode())
        .isEqualTo(GenerationAudit.MODEL_CALL_FAILED);
  }
}
