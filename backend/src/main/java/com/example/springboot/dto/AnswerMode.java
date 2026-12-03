package com.example.springboot.dto;

/**
 * 回答产生方式。
 *
 * <ul>
 *   <li>{@link #DIRECT} 直接使用检索到的标准答案，未调用大模型；</li>
 *   <li>{@link #GENERATED} 由大模型基于证据生成，且已通过真实性校验；</li>
 *   <li>{@link #FALLBACK} 降级回答：模型调用失败后，用已取得的本地知识原文作答，
 *       正文带固定前缀，{@code degraded=true}。</li>
 * </ul>
 *
 * <p>注意：只有真正调用模型并成功产出、且通过校验的回答才允许标为 {@code GENERATED}；
 * 模型不可用时的回退一律标 {@code FALLBACK}，禁止伪装成生成结果。
 */
public enum AnswerMode {
  DIRECT,
  FALLBACK,
  GENERATED
}
