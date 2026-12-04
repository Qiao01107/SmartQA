package com.example.springboot.model;

/**
 * Mock 模型的模拟场景。
 *
 * <p>用于在不接入真实供应商的前提下，稳定复现「正常 / 各类故障」的完整调用链路。
 * 每个场景都能被单元测试确定性触发，不依赖网络、时钟抖动或外部服务。
 */
public enum MockScenario {

  /** 正常生成：用本次请求里真实的 Evidence 组织回答并引用其真实证据 ID。 */
  NORMAL,

  /** 空响应：上游返回空内容。 */
  EMPTY_RESPONSE,

  /** 非法结构：响应缺少必要字段（answer / citedEvidenceIds 均为 null）。 */
  INVALID_STRUCTURE,

  /** 超时：以可控延迟模拟超过调用预算。 */
  TIMEOUT,

  /** HTTP 429 限流。 */
  RATE_LIMITED_429,

  /** HTTP 5xx 服务端错误。 */
  SERVER_ERROR_5XX,

  /** HTTP 401 鉴权失败。 */
  AUTH_FAILED_401,

  /** HTTP 403 鉴权失败（权限不足）。 */
  AUTH_FAILED_403,

  /** 伪造证据 ID：回答基于真实证据，但引用里混入不存在的 ID。 */
  FORGED_EVIDENCE_ID,

  /** 请求没有任何证据时仍被要求生成：必须拒绝，而不是凭空作答。 */
  NO_EVIDENCE,

  /**
   * 把历史回答当知识（M6 专用场景）。
   *
   * <p>模拟一种真实存在的退化行为：模型无视本轮证据，直接复述上一轮的回答并引用历史里的来源编号。
   * 用于验证「历史不得成为事实依据」在编排层真的被拦住——判据是结果必须被
   * {@code GeneratedAnswerValidator} 拒绝，而<b>不是</b>返回 SUCCESS。
   */
  HISTORY_AS_KNOWLEDGE
}
