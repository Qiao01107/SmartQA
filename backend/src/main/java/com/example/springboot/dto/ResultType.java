package com.example.springboot.dto;

/**
 * 处理结果语义（兼容需求文档 T 的五类结果），与 {@link QaStatus} 配合使用。
 *
 * <p>实际映射关系（M4 后全部取值均可能产生）：
 * <ul>
 *   <li>SUCCESS + DIRECT → {@link #DIRECT}</li>
 *   <li>SUCCESS + GENERATED → {@link #NORMAL}（模型生成且校验通过）</li>
 *   <li>SUCCESS + FALLBACK → {@link #FALLBACK}（模型失败，回退本地知识原文）</li>
 *   <li>INSUFFICIENT → {@link #INSUFFICIENT}</li>
 *   <li>ERROR → {@link #ERROR}</li>
 * </ul>
 *
 * <p>约束：{@link #FALLBACK} 与 {@link #NORMAL} 不可互换——
 * 前者代表「模型没成功、答案是本地原文」，后者代表「模型成功生成」，
 * 调用方据此可以机械区分是否发生过降级。
 */
public enum ResultType {
  NORMAL,
  DIRECT,
  FALLBACK,
  INSUFFICIENT,
  ERROR
}
