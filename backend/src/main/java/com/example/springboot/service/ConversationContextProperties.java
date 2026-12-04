package com.example.springboot.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 多轮上下文（送入模型的历史对话）预算配置。
 *
 * <p>为什么单独成类而不是写死常量：上下文长度直接决定 token 成本与「历史污染」的风险，
 * 部署方需要在不改代码的前提下收紧或放宽；同时也是验收时「限制确实生效」的可配置证据。
 *
 * <p>默认值偏保守（3 轮 / 800 字 / 单条 240 字）：多轮问答的价值主要在「指代」，
 * 3 轮足够覆盖「他是谁 → 他职称 → 他学院」这类链式追问；再长只会抬高成本与串味风险。
 *
 * <p>所有值在 setter 中做区间收敛，配置写错（负数、超大）不会让上下文失控。
 */
@Component
@ConfigurationProperties(prefix = "qa.context")
public class ConversationContextProperties {

  /** 默认参与模型的历史轮数（1 轮 = 1 问 + 1 答）。 */
  public static final int DEFAULT_MAX_TURNS = 3;

  /** 默认历史总字数上限。 */
  public static final int DEFAULT_MAX_CHARS = 800;

  /** 默认单条历史消息字数上限。 */
  public static final int DEFAULT_MAX_MESSAGE_CHARS = 240;

  /** 轮数硬上限：即使误配也不允许把整段会话塞进模型。 */
  public static final int HARD_MAX_TURNS = 10;

  /** 总字数硬上限。 */
  public static final int HARD_MAX_CHARS = 4000;

  /** 单条字数硬上限。 */
  public static final int HARD_MAX_MESSAGE_CHARS = 1200;

  private int maxTurns = DEFAULT_MAX_TURNS;

  private int maxChars = DEFAULT_MAX_CHARS;

  private int maxMessageChars = DEFAULT_MAX_MESSAGE_CHARS;

  public int getMaxTurns() {
    return maxTurns;
  }

  /** 0 表示关闭历史上下文（退化为单轮），不接受负数。 */
  public void setMaxTurns(int maxTurns) {
    this.maxTurns = Math.max(0, Math.min(HARD_MAX_TURNS, maxTurns));
  }

  public int getMaxChars() {
    return maxChars;
  }

  /** 0 表示关闭历史上下文，不接受负数。 */
  public void setMaxChars(int maxChars) {
    this.maxChars = Math.max(0, Math.min(HARD_MAX_CHARS, maxChars));
  }

  public int getMaxMessageChars() {
    return maxMessageChars;
  }

  /** 小于 40 的消息没有可用信息量，按 40 兜底。 */
  public void setMaxMessageChars(int maxMessageChars) {
    this.maxMessageChars = Math.max(40, Math.min(HARD_MAX_MESSAGE_CHARS, maxMessageChars));
  }

  @Override
  public String toString() {
    return "ConversationContextProperties{maxTurns=" + maxTurns + ", maxChars=" + maxChars
        + ", maxMessageChars=" + maxMessageChars + '}';
  }
}
