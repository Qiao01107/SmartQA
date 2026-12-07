package com.example.springboot.dto;

/**
 * 证据门禁给出的处理方式。
 *
 * <p>四类取值与任务书第 3.1 节的四种情形一一对应，不允许再用字符串或布尔值临时表达：
 * <ul>
 *   <li>{@link #DIRECT} 已有可直接使用的完整标准答案（FAQ 精确命中 / 模板命中 / 图谱三元组拼句）；</li>
 *   <li>{@link #GENERATE} 没有完整标准答案，但证据足以支撑「基于证据生成」；</li>
 *   <li>{@link #INSUFFICIENT} 没有证据或证据不足，禁止自由生成事实；</li>
 *   <li>{@link #SOURCE_FAILURE} 检索来源失效，属于系统故障，不能表述成「知识库没有」。</li>
 * </ul>
 */
public enum EvidenceDecision {
  DIRECT,
  GENERATE,
  INSUFFICIENT,
  SOURCE_FAILURE
}
