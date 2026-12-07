package com.example.springboot.dto;

/**
 * 生成结果校验结论。
 *
 * <p>{@code errorCode} 是稳定编码，供编排层决定对外错误码与日志聚合；
 * {@code message} 是内部说明（不含模型原始响应与任何凭据），不直接返回给用户。
 */
public class GenerationAudit {

  /** 通过校验。 */
  public static final String PASSED = "PASSED";

  /** 模型调用本身失败（空响应、超时、429、5xx、401/403 等）。 */
  public static final String MODEL_CALL_FAILED = "MODEL_CALL_FAILED";

  /** 模型结果自称成功但来源标记非法（例如 DISABLED 却给了答案）。 */
  public static final String MODEL_MODE_INVALID = "MODEL_MODE_INVALID";

  /** 生成为空。 */
  public static final String EMPTY_ANSWER = "EMPTY_ANSWER";

  /** 生成文本超出长度上限。 */
  public static final String ANSWER_TOO_LONG = "ANSWER_TOO_LONG";

  /** 没有任何引用。 */
  public static final String NO_CITATION = "NO_CITATION";

  /** 引用了不在 allowedEvidenceIds 中的证据（伪造来源）。 */
  public static final String FORGED_CITATION = "FORGED_CITATION";

  /** 引用了未被回答实际使用的证据。 */
  public static final String UNUSED_CITATION = "UNUSED_CITATION";

  /** 回答远超引用证据所能支撑的篇幅，疑似无依据扩展。 */
  public static final String UNGROUNDED_EXPANSION = "UNGROUNDED_EXPANSION";

  private final boolean valid;
  private final String errorCode;
  private final String message;

  private GenerationAudit(boolean valid, String errorCode, String message) {
    this.valid = valid;
    this.errorCode = errorCode;
    this.message = message == null ? "" : message;
  }

  /** 构造一个通过的结论。 */
  public static GenerationAudit passed() {
    return new GenerationAudit(true, PASSED, "生成结果通过校验");
  }

  /** 构造一个拒绝的结论。 */
  public static GenerationAudit rejected(String errorCode, String message) {
    return new GenerationAudit(false, errorCode, message);
  }

  public boolean isValid() {
    return valid;
  }

  public String getErrorCode() {
    return errorCode;
  }

  public String getMessage() {
    return message;
  }

  @Override
  public String toString() {
    return "GenerationAudit{valid=" + valid + ", errorCode=" + errorCode + ", message=" + message
        + '}';
  }
}
