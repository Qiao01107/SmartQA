package com.example.springboot.model;

/**
 * 模型调用的消息角色。
 *
 * <p>对齐 OpenAI 兼容协议的三种角色，但<b>不</b>直接复用任何供应商 SDK 的枚举，
 * 保证编排层与协议解耦：换供应商时只需在适配器里做一次映射。
 *
 * <p>语义边界（违反即为缺陷）：
 * <ul>
 *   <li>{@link #SYSTEM} 只承载编排层给出的硬约束，<b>永不</b>来自用户输入或知识库正文；</li>
 *   <li>{@link #USER} 要么是本轮问题，要么是历史轮次的用户提问；</li>
 *   <li>{@link #ASSISTANT} 在历史中出现时表示「上几轮的回答」，它是<b>不可信参考</b>，
 *       不是知识来源，不得据此生成事实（详见 {@code ConversationContextBuilder}）。</li>
 * </ul>
 */
public enum ConversationRole {

  /** 系统指令：角色、引用规则、禁止编造等硬约束。 */
  SYSTEM("system"),

  /** 用户消息。 */
  USER("user"),

  /** 助手消息（本轮生成结果或历史回答）。 */
  ASSISTANT("assistant");

  private final String wireName;

  ConversationRole(String wireName) {
    this.wireName = wireName;
  }

  /** 协议中的小写角色名。 */
  public String wireName() {
    return wireName;
  }
}
