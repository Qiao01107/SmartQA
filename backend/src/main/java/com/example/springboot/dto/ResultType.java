package com.example.springboot.dto;

/**
 * 处理结果语义（兼容需求文档 T 的五类结果），与 {@link QaStatus} 配合使用。
 *
 * <p>映射关系（本阶段实际只会出现前三项中的两类）：
 * <ul>
 *   <li>SUCCESS + DIRECT → {@link #DIRECT}</li>
 *   <li>SUCCESS + FALLBACK → {@link #FALLBACK}（本阶段不产生）</li>
 *   <li>SUCCESS + GENERATED → {@link #NORMAL}（本阶段不产生）</li>
 *   <li>INSUFFICIENT → {@link #INSUFFICIENT}</li>
 *   <li>ERROR → {@link #ERROR}</li>
 * </ul>
 *
 * <p>{@link #NORMAL} 与 {@link #FALLBACK} 保留取值是为了后续阶段扩展时不再改动接口契约。
 */
public enum ResultType {
  NORMAL,
  DIRECT,
  FALLBACK,
  INSUFFICIENT,
  ERROR
}
