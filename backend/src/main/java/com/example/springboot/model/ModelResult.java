package com.example.springboot.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 一次模型调用的输出。
 *
 * <p>关键约束：
 * <ul>
 *   <li>{@code success=false} 时 {@code answer} 必须为空，编排层<b>不得</b>把它包装成
 *       SUCCESS + GENERATED；</li>
 *   <li>{@code citedEvidenceIds} 只是「模型声称引用了哪些证据」，<b>是否合法由编排层校验</b>，
 *       不能因为模型「说了」就当作已核实；</li>
 *   <li>{@code errorMessage} 是内部安全摘要，不含凭据、请求头、堆栈或完整上游响应体。</li>
 * </ul>
 */
public class ModelResult {

  /** 生成文本；失败时为 null 或空串。 */
  private String answer;

  /** 模型声称引用的证据 ID（可能为空、可能包含非法 ID，交由校验层处理）。 */
  private List<String> citedEvidenceIds = new ArrayList<>();

  /** 结果来源：MOCK / REAL / DISABLED。 */
  private ModelMode modelMode = ModelMode.DISABLED;

  /** 是否成功产出可用结构（不代表内容已被核实）。 */
  private boolean success;

  /** 失败分类；success=true 时为 null。 */
  private ModelErrorType errorType;

  /** 内部安全摘要。 */
  private String errorMessage;

  /** 本次调用耗时（毫秒）。 */
  private long latencyMs;

  /** 上游 HTTP 状态码（若可获取），用于区分 401 / 403 / 429 / 5xx；Mock 场景同样如实填写。 */
  private Integer upstreamStatus;

  public ModelResult() {
  }

  /** 成功结果。 */
  public static ModelResult success(ModelMode mode, String answer, List<String> cited,
      long latencyMs, Integer upstreamStatus) {
    ModelResult result = new ModelResult();
    result.success = true;
    result.modelMode = mode;
    result.answer = answer;
    result.citedEvidenceIds = cited == null ? new ArrayList<>() : new ArrayList<>(cited);
    result.latencyMs = latencyMs;
    result.upstreamStatus = upstreamStatus;
    return result;
  }

  /** 失败结果。 */
  public static ModelResult failure(ModelMode mode, ModelErrorType errorType, String errorMessage,
      long latencyMs, Integer upstreamStatus) {
    ModelResult result = new ModelResult();
    result.success = false;
    result.modelMode = mode;
    result.errorType = errorType;
    result.errorMessage = errorMessage;
    result.latencyMs = latencyMs;
    result.upstreamStatus = upstreamStatus;
    return result;
  }

  public String getAnswer() {
    return answer;
  }

  public void setAnswer(String answer) {
    this.answer = answer;
  }

  public List<String> getCitedEvidenceIds() {
    return citedEvidenceIds == null ? List.of() : Collections.unmodifiableList(citedEvidenceIds);
  }

  public void setCitedEvidenceIds(List<String> citedEvidenceIds) {
    this.citedEvidenceIds = citedEvidenceIds == null ? null : new ArrayList<>(citedEvidenceIds);
  }

  public ModelMode getModelMode() {
    return modelMode;
  }

  public void setModelMode(ModelMode modelMode) {
    this.modelMode = modelMode;
  }

  public boolean isSuccess() {
    return success;
  }

  public void setSuccess(boolean success) {
    this.success = success;
  }

  public ModelErrorType getErrorType() {
    return errorType;
  }

  public void setErrorType(ModelErrorType errorType) {
    this.errorType = errorType;
  }

  public String getErrorMessage() {
    return errorMessage;
  }

  public void setErrorMessage(String errorMessage) {
    this.errorMessage = errorMessage;
  }

  public long getLatencyMs() {
    return latencyMs;
  }

  public void setLatencyMs(long latencyMs) {
    this.latencyMs = latencyMs;
  }

  public Integer getUpstreamStatus() {
    return upstreamStatus;
  }

  public void setUpstreamStatus(Integer upstreamStatus) {
    this.upstreamStatus = upstreamStatus;
  }
}
