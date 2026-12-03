package com.example.springboot.dto;

/**
 * 统一问答的处理状态（对外主状态，取值以需求文档 R 的 §6 为准）。
 *
 * <ul>
 *   <li>{@link #SUCCESS} 已得到可靠答案（本阶段只可能是 DIRECT）；</li>
 *   <li>{@link #INSUFFICIENT} 检索源均可用，但没有足够证据支撑回答；</li>
 *   <li>{@link #ERROR} 检索源失败或内部异常，无法给出可靠结论。</li>
 * </ul>
 *
 * <p>五种业务结果语义由 {@link ResultType} 承载，两者字段分离、不混用同一枚举。
 */
public enum QaStatus {
  SUCCESS,
  INSUFFICIENT,
  ERROR
}
