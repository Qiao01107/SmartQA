package com.example.springboot.model;

/**
 * 模型结果的来源标记。
 *
 * <p>本阶段只有三种可能，且必须如实标注：
 * <ul>
 *   <li>{@link #MOCK} 由 {@link MockModelClient} 产生，<b>不是</b>真实大模型输出；</li>
 *   <li>{@link #REAL} 由真实供应商适配器产生（本阶段不存在任何实现，禁止虚标）；</li>
 *   <li>{@link #DISABLED} 模型能力未启用，没有产生任何生成结果。</li>
 * </ul>
 *
 * <p>硬性约束：Mock 结果不得标为 {@code REAL}；Mock 成功不得计入真实模型 API 成功率；
 * 真实模型不可用时不得静默切换到 Mock。
 */
public enum ModelMode {
  MOCK,
  REAL,
  DISABLED
}
