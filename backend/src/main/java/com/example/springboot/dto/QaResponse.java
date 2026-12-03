package com.example.springboot.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * 统一问答响应。
 *
 * <p>{@code status} / {@code answerMode} / {@code resultType} 三个字段语义分离，禁止混用：
 * 主状态取值以需求文档 R 的 §6 为准，五类业务结果语义由 {@code resultType} 承载。
 *
 * <p>{@code code} 与 HTTP 状态码保持一致（200 成功/证据不足、400 参数非法、503 依赖不可用），
 * 便于前端按 HTTP 语义处理，也便于日志对齐。
 *
 * <p>{@code sources} 是对任务书「记录来源状态」的落地：部分来源失败但整体成功时，
 * 调用方仍能看到失败的是哪一个来源，而不是被静默吞掉。
 */
public class QaResponse {

  /** 与 HTTP 状态一致的结果码。 */
  private int code = 200;

  /** 安全提示文案（不含堆栈、SQL、内部路径）。 */
  private String message = "";

  /** 稳定错误码，成功时为 null。 */
  private String errorCode;

  /** 回答正文；证据不足时是明确提示，参数非法时为 null。 */
  private String answer;

  private QaStatus status = QaStatus.ERROR;

  /** 未产出答案时为 null。 */
  private AnswerMode answerMode;

  private ResultType resultType = ResultType.ERROR;

  private List<Evidence> evidence = new ArrayList<>();

  private String requestId;

  /**
   * 生成结果的来源标记：MOCK / REAL / DISABLED。
   *
   * <p>只在真正调用模型时出现；DIRECT / INSUFFICIENT / 参数非法时为 null。
   * 单独用字段承载而不是塞进 {@code message}，是为了让调用方可以机械地判断
   * 「这条回答是不是模拟模型产出的」，避免把 Mock 当成真实大模型结果。
   */
  private String modelMode;

  private List<RetrievalSource> sources = new ArrayList<>();

  public int getCode() {
    return code;
  }

  public void setCode(int code) {
    this.code = code;
  }

  public String getMessage() {
    return message;
  }

  public void setMessage(String message) {
    this.message = message;
  }

  public String getErrorCode() {
    return errorCode;
  }

  public void setErrorCode(String errorCode) {
    this.errorCode = errorCode;
  }

  public String getAnswer() {
    return answer;
  }

  public void setAnswer(String answer) {
    this.answer = answer;
  }

  public QaStatus getStatus() {
    return status;
  }

  public void setStatus(QaStatus status) {
    this.status = status;
  }

  public AnswerMode getAnswerMode() {
    return answerMode;
  }

  public void setAnswerMode(AnswerMode answerMode) {
    this.answerMode = answerMode;
  }

  public ResultType getResultType() {
    return resultType;
  }

  public void setResultType(ResultType resultType) {
    this.resultType = resultType;
  }

  public List<Evidence> getEvidence() {
    return evidence;
  }

  public void setEvidence(List<Evidence> evidence) {
    this.evidence = evidence == null ? new ArrayList<>() : evidence;
  }

  public String getRequestId() {
    return requestId;
  }

  public void setRequestId(String requestId) {
    this.requestId = requestId;
  }

  public List<RetrievalSource> getSources() {
    return sources;
  }

  public void setSources(List<RetrievalSource> sources) {
    this.sources = sources == null ? new ArrayList<>() : sources;
  }

  public String getModelMode() {
    return modelMode;
  }

  public void setModelMode(String modelMode) {
    this.modelMode = modelMode;
  }
}
