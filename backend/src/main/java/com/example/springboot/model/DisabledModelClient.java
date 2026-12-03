package com.example.springboot.model;

/**
 * 模型能力未启用时的显式实现。
 *
 * <p>它<b>不是</b> Mock：不产生任何回答、不模拟成功，只返回 {@link ModelErrorType#DISABLED}，
 * 让编排层能明确回 {@code LLM_DISABLED}，而不是让模型调用「好像成功了」。
 *
 * <p>默认运行（{@code LLM_ENABLED=false}）装配的就是本类；此时知识库直答能力完全不受影响。
 */
public class DisabledModelClient implements ModelClient {

  private final String reason;

  public DisabledModelClient() {
    this("LLM 未启用");
  }

  public DisabledModelClient(String reason) {
    this.reason = reason == null ? "LLM 未启用" : reason;
  }

  @Override
  public ModelResult generate(ModelRequest request) {
    return ModelResult.failure(ModelMode.DISABLED, ModelErrorType.DISABLED, reason, 0L, null);
  }

  public String getReason() {
    return reason;
  }
}
