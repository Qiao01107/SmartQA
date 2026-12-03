package com.example.springboot.dto;

/**
 * 回答产生方式。
 *
 * <ul>
 *   <li>{@link #DIRECT} 直接使用检索到的标准答案，未调用大模型；</li>
 *   <li>{@link #FALLBACK} 降级回答（本阶段不使用，预留给后续降级链路）；</li>
 *   <li>{@link #GENERATED} 由大模型基于证据生成（保留枚举值，本阶段不实现）。</li>
 * </ul>
 *
 * <p>注意：只有真正调用模型并成功产出时才允许标为 {@code GENERATED}，
 * 本阶段任何回答都不得标记为该值。
 */
public enum AnswerMode {
  DIRECT,
  FALLBACK,
  GENERATED
}
