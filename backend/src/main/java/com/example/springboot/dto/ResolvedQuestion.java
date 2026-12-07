package com.example.springboot.dto;

/**
 * 指代消解结果（M2）。
 *
 * <p>原问题与改写后问题<b>都</b>会被保存：改写只用于本轮检索，
 * 用户实际说了什么必须原样留档，便于审计与纠错。
 *
 * <p>{@code reason} 是稳定编码（{@link com.example.springboot.service.ContextResolver} 的常量），
 * 不写自由文本，便于统计「多少轮真的用到了上下文」。
 */
public class ResolvedQuestion {

  /** 未改写。 */
  public static final String REASON_NONE = "NONE";

  /** 代词替换（他/她/它/这个…）。 */
  public static final String REASON_PRONOUN = "PRONOUN_RESOLVED";

  /** 省略补全（只有「为什么」「还有呢」这类追问）。 */
  public static final String REASON_ELLIPTICAL = "ELLIPTICAL_COMPLETED";

  private final String original;
  private final String resolved;
  private final boolean applied;
  private final String reason;

  public ResolvedQuestion(String original, String resolved, boolean applied, String reason) {
    this.original = original == null ? "" : original;
    this.resolved = resolved == null ? this.original : resolved;
    this.applied = applied;
    this.reason = reason == null ? REASON_NONE : reason;
  }

  /** 未改写结果。 */
  public static ResolvedQuestion unchanged(String question) {
    String safe = question == null ? "" : question;
    return new ResolvedQuestion(safe, safe, false, REASON_NONE);
  }

  public String getOriginal() {
    return original;
  }

  public String getResolved() {
    return resolved;
  }

  public boolean isApplied() {
    return applied;
  }

  public String getReason() {
    return reason;
  }
}
