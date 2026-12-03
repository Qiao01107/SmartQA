package com.example.springboot.model;

/**
 * 模型调用失败的分类。
 *
 * <p>分类的目的不是「对用户展示技术细节」，而是让编排层能区分：
 * 上游限流/超时属于<b>可重试的暂时故障</b>；鉴权失败与非法响应属于<b>不应重试</b>的问题；
 * 未启用则根本不是故障。用户可见文案一律由编排层的安全提示承担，本枚举只进日志与内部审计。
 */
public enum ModelErrorType {

  /** 上游返回空内容。 */
  EMPTY_RESPONSE,

  /** 响应结构不合法（缺少必要字段、类型错误）。 */
  INVALID_STRUCTURE,

  /** 调用超时（超过本次调用预算）。 */
  TIMEOUT,

  /** 上游限流（HTTP 429）。 */
  RATE_LIMITED,

  /** 网络连接失败（连接被拒、DNS 失败、连接被重置等）。属于可重试的临时故障。 */
  NETWORK_ERROR,

  /** 上游服务端错误（HTTP 5xx）。 */
  UPSTREAM_SERVER_ERROR,

  /** 上游鉴权失败（HTTP 401 / 403）。 */
  AUTH_FAILED,

  /** 请求中没有可用的证据，按设计不得调用模型。 */
  NO_EVIDENCE,

  /** 模型能力未启用。 */
  DISABLED,

  /** 其它未归类异常（不含堆栈与凭据）。 */
  UNKNOWN
}
