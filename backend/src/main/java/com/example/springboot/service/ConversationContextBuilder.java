package com.example.springboot.service;

import com.example.springboot.entity.QaMessage;
import com.example.springboot.model.ConversationMessage;
import com.example.springboot.model.ConversationRole;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 把落库的会话消息裁剪成「可以安全送进模型」的上下文窗口（M6）。
 *
 * <p><b>为什么需要独立一层</b>：{@link ContextResolver} 解决的是「本轮该拿什么问题去检索」，
 * 它做的是<b>改写</b>；这里解决的是「要不要把历史交给模型、交多少、以什么形态交」，
 * 做的是<b>过滤与预算</b>。两件事混在一起会让「改写错了」和「上下文给多了」无法分别定位。
 *
 * <p><b>安全规则（逐条对应任务书要求）</b>：
 * <ol>
 *   <li><b>只取当前会话当前代次</b>：入参由 {@code SessionService.prepare} 按
 *       {@code session_id + context_epoch} 查好，重置后的旧消息<b>不会</b>出现在这里；</li>
 *   <li><b>失败轮次整轮不进上下文</b>：只有 {@code status=SUCCESS} 且有正文的助手消息才算「可用回答」；
 *       没有可用回答的那一轮，连提问也一起丢弃——{@code ERROR} / {@code INSUFFICIENT} 的回答本身就是
 *       「不知道」或报错文案，把它们（或只把提问）喂回模型等于暗示模型「上一轮就是这么答的」；</li>
 *   <li><b>历史里的证据编号一律抹掉</b>：历史回答中可能出现上一轮的 {@code EV-xxx}，
 *       若原样传给模型，模型可能直接复述旧编号；而本轮 {@code allowedEvidenceIds}
 *       只含本轮证据，复述旧编号必然被 {@code GeneratedAnswerValidator} 判为伪造引用。
 *       与其让校验兜底，不如在入口就消除诱因；</li>
 *   <li><b>有条数、总字数、单条字数三重预算</b>：从最近往前取，超出即停，永远保留最近的；</li>
 *   <li><b>窗口以用户提问开头</b>：裁掉开头孤立的助手消息，避免模型看到「没有问题的回答」；</li>
 *   <li><b>不产出 SYSTEM 消息</b>：历史里的任何内容都无权改变系统约束。</li>
 * </ol>
 *
 * <p><b>能力边界</b>：本类不做语义判断，也无法证明「历史一定没被模型当知识用」——
 * 这件事由「历史不进 evidence / 不进允许引用集合」与生成校验共同保证，而不是靠本类。
 */
@Service
public class ConversationContextBuilder {

  private static final Logger log = LoggerFactory.getLogger(ConversationContextBuilder.class);

  /** 历史回答被截断时追加的标记，让模型知道这条消息不完整。 */
  public static final String TRUNCATED_MARK = "…（已截断）";

  /** 证据编号（形如 EV-FAQ-001）在历史中替换成的占位符。 */
  public static final String EVIDENCE_ID_MASK = "[历史来源已移除]";

  /** 字数预算不足时，回答至少要能留下的字符数；低于此值就整轮丢弃，避免只留半句话。 */
  private static final int MIN_PARTIAL_CHARS = 20;

  /** 历史回答中可能出现的证据编号形态。只匹配本系统使用的 {@code EV-} 前缀，避免误伤正文。 */
  private static final Pattern EVIDENCE_ID = Pattern.compile("\\bEV-[A-Za-z0-9_-]{1,64}\\b");

  private final ConversationContextProperties properties;

  public ConversationContextBuilder(ConversationContextProperties properties) {
    this.properties = properties;
  }

  /** 按配置预算构建上下文窗口。 */
  public List<ConversationMessage> build(List<QaMessage> history) {
    return build(history, properties.getMaxTurns(), properties.getMaxChars(),
        properties.getMaxMessageChars());
  }

  /**
   * 按显式预算构建上下文窗口（便于测试逐项验证限制生效）。
   *
   * @param history         历史消息（按时间正序）；null / 空 返回空列表
   * @param maxTurns        最多纳入的轮数（用户提问条数），0 表示关闭
   * @param maxChars        总字数上限，0 表示关闭
   * @param maxMessageChars 单条字数上限
   * @return 不可变的历史消息列表（正序，可能为空）
   */
  public List<ConversationMessage> build(List<QaMessage> history, int maxTurns, int maxChars,
      int maxMessageChars) {
    if (history == null || history.isEmpty() || maxTurns <= 0 || maxChars <= 0) {
      return List.of();
    }

    List<ConversationMessage> newestFirst = new ArrayList<>();
    int usedChars = 0;
    int turns = 0;
    String pendingAnswer = null;
    boolean budgetExhausted = false;

    // 从最近往前扫，按「用户提问 + 紧随其后的回答」成对收集。
    // 这样既不会出现「有提问没回答」的半轮上下文，也不会出现孤立的回答。
    for (int index = history.size() - 1; index >= 0; index--) {
      QaMessage message = history.get(index);
      if (message == null || message.getRole() == null) {
        continue;
      }
      if (QaMessage.ROLE_ASSISTANT.equals(message.getRole())) {
        // 失败轮次的回答会把 pendingAnswer 清空，使这一轮整体被丢弃。
        pendingAnswer = isUsableAnswer(message) ? message.getAnswer() : null;
        continue;
      }
      if (!QaMessage.ROLE_USER.equals(message.getRole())) {
        // 未知角色（未来可能新增）一律不进上下文。
        continue;
      }
      if (pendingAnswer == null) {
        continue;
      }
      if (turns >= maxTurns) {
        budgetExhausted = true;
        break;
      }

      String userText = clean(
          firstNonBlank(message.getResolvedQuestion(), message.getOriginalQuestion()),
          maxMessageChars);
      String answerText = clean(pendingAnswer, maxMessageChars);
      if (userText.isEmpty() || answerText.isEmpty()) {
        continue;
      }

      int remaining = maxChars - usedChars;
      if (userText.length() + answerText.length() > remaining) {
        // 预算不足：先尝试只保留「提问 + 截断后的回答」；连提问都放不下就停止。
        int answerBudget = remaining - userText.length() - TRUNCATED_MARK.length();
        if (answerBudget < MIN_PARTIAL_CHARS) {
          budgetExhausted = true;
          break;
        }
        answerText = answerText.length() <= answerBudget
            ? answerText
            : answerText.substring(0, answerBudget) + TRUNCATED_MARK;
      }

      usedChars += userText.length() + answerText.length();
      // newestFirst 是倒序收集：先放回答、再放提问，反转后即「提问 → 回答」。
      newestFirst.add(new ConversationMessage(ConversationRole.ASSISTANT, answerText));
      newestFirst.add(new ConversationMessage(ConversationRole.USER, userText));
      turns++;
      pendingAnswer = null;
    }

    List<ConversationMessage> chronological = new ArrayList<>(newestFirst);
    java.util.Collections.reverse(chronological);
    // 裁掉开头孤立的助手消息：模型看到的窗口必须从「用户提问」开始。
    while (!chronological.isEmpty()
        && chronological.get(0).getRole() != ConversationRole.USER) {
      chronological.remove(0);
    }

    if (log.isDebugEnabled()) {
      log.debug("[上下文] 历史窗口构建完成，候选 {} 条 → 采用 {} 条，{} 字，预算={}/{}/{}，触顶={}",
          history.size(), chronological.size(), usedChars, maxTurns, maxChars, maxMessageChars,
          budgetExhausted);
    }
    return List.copyOf(chronological);
  }

  /**
   * 历史回答是否可用作上下文。
   *
   * <p>只接受「成功且有正文」的回答：失败轮次的文案（报错、证据不足、降级前缀）
   * 不代表任何事实，喂给模型只会让它误以为那是已知结论。
   */
  private boolean isUsableAnswer(QaMessage message) {
    return "SUCCESS".equals(message.getStatus())
        && message.getAnswer() != null
        && !message.getAnswer().isBlank();
  }

  /**
   * 安全清洗单条历史正文。
   *
   * <p>顺序很关键：先抹证据编号，再压缩空白，最后截断——否则截断可能把编号切成半截，
   * 正则就再也匹配不到了。
   */
  private String clean(String text, int maxMessageChars) {
    if (text == null) {
      return "";
    }
    String cleaned = EVIDENCE_ID.matcher(text).replaceAll(EVIDENCE_ID_MASK);
    cleaned = cleaned.replaceAll("\\s+", " ").trim();
    if (cleaned.length() > maxMessageChars) {
      int keep = Math.max(1, maxMessageChars - TRUNCATED_MARK.length());
      cleaned = cleaned.substring(0, keep) + TRUNCATED_MARK;
    }
    return cleaned;
  }

  private static String firstNonBlank(String first, String second) {
    if (first != null && !first.isBlank()) {
      return first;
    }
    return second != null && !second.isBlank() ? second : null;
  }

  /** 当前生效的预算，供日志与验收报告引用。 */
  public String describeLimits() {
    return properties.getMaxTurns() + " 轮/" + properties.getMaxChars() + " 字/单条 "
        + properties.getMaxMessageChars() + " 字";
  }
}
