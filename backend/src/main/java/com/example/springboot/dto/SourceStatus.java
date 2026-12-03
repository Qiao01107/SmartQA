package com.example.springboot.dto;

/**
 * 单个检索来源在本轮请求中的状态。
 *
 * <p>四种状态必须严格区分，不能把「查询失败」当成「没有命中」：
 * <ul>
 *   <li>{@link #OK} 查询成功且产出可用知识；</li>
 *   <li>{@link #EMPTY} 查询成功但没有可用知识（真的没有）；</li>
 *   <li>{@link #FAILED} 查询过程抛错，知识可用性未知；</li>
 *   <li>{@link #DISABLED} 本阶段该来源未启用或被主动跳过。</li>
 * </ul>
 */
public enum SourceStatus {
  OK,
  EMPTY,
  FAILED,
  DISABLED
}
