package com.example.springboot.service;

import com.example.springboot.dto.ResolvedQuestion;
import com.example.springboot.entity.QaMessage;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 多轮上下文解析（M2）：指代消解 + 省略补全。
 *
 * <p><b>为什么用规则而不是模型</b>：改写会直接影响检索结果，一旦改写错误，
 * 就会把用户没问的东西当成问题去查（例如把「那软件工程呢」补成「计算机软件工程呢」）。
 * 因此这里只做两种<b>可解释、可回滚</b>的改写：
 * <ol>
 *   <li><b>代词替换</b>：问题里出现「他/她/它/这个/那个/该/其/上述」时，
 *       用上一轮问题的主题词替换代词（他所属什么学院 → 张三所属什么学院）；</li>
 *   <li><b>省略补全</b>：问题里除了疑问词/话语词之外<b>没有任何内容词</b>时，
 *       把上一轮主题补在前面（为什么 → 张三为什么）。</li>
 * </ol>
 *
 * <p>只要问题自身已经带有内容词（例如「那软件工程呢」里的「软件工程」），就<b>不改写</b>——
 * 宁可少补，也不能把用户明确说出的主题覆盖掉。
 *
 * <p>上下文只取最近 {@value #MAX_CONTEXT_MESSAGES} 条、且总字数不超过
 * {@value #MAX_CONTEXT_CHARS}；重置上下文后，旧代次消息不再参与解析。
 */
@Service
public class ContextResolver {

  /** 参与上下文的最大消息条数（USER + ASSISTANT）。 */
  public static final int MAX_CONTEXT_MESSAGES = 6;

  /** 上下文最大字符数（只统计问题与回答正文）。 */
  public static final int MAX_CONTEXT_CHARS = 1200;

  /** 主题词最大长度，避免把整句当成主题。 */
  private static final int MAX_TOPIC_LENGTH = 12;

  /** 代词：出现即替换为主题。 */
  private static final List<String> PRONOUNS = List.of(
      "它", "他", "她", "这个", "那个", "该", "其", "上述", "刚才");

  /** 疑问词 / 话语词：不能作为主题，也不能算「自带内容」。 */
  private static final Set<String> NON_CONTENT_WORDS = Set.of(
      "什么", "哪些", "哪个", "怎么", "怎样", "如何", "为什么", "多少", "是否", "可以",
      "请问", "还有", "具体", "详细", "继续", "然后", "再说", "一下", "介绍", "解释",
      "说说", "意思", "定义", "呢", "吗", "吧");

  private final TokenizerService tokenizerService;
  private final QueryNormalizer queryNormalizer;

  public ContextResolver(TokenizerService tokenizerService, QueryNormalizer queryNormalizer) {
    this.tokenizerService = tokenizerService;
    this.queryNormalizer = queryNormalizer;
  }

  /**
   * 结合历史解析本轮问题。
   *
   * @param question 本轮原始问题
   * @param history  历史消息（按时间正序，可为空）
   * @return 解析结果；无法安全改写时返回原问题
   */
  public ResolvedQuestion resolve(String question, List<QaMessage> history) {
    String original = question == null ? "" : question.trim();
    if (original.isEmpty() || history == null || history.isEmpty()) {
      return ResolvedQuestion.unchanged(original);
    }
    String topic = lastTopic(history);
    if (topic == null) {
      return ResolvedQuestion.unchanged(original);
    }
    List<String> terms = contentTerms(original);

    // 1) 代词替换：只在代词「独立成词」时生效。
    //    不能用 contains + replace 全量替换：「应该」「其他」「其中」「尤其」里的字
    //    会被误判成代词，把问题改写成「应软件工程怎么理解」「其软件工程」。
    int[] pronoun = firstStandalonePronoun(original);
    if (pronoun != null) {
      String replaced = (original.substring(0, pronoun[0]) + topic
          + original.substring(pronoun[0] + pronoun[1])).trim();
      if (!replaced.equals(original) && !replaced.isEmpty()) {
        return new ResolvedQuestion(original, replaced, true, ResolvedQuestion.REASON_PRONOUN);
      }
    }

    // 2) 省略补全：问题自身没有任何内容词时才补主题。
    if (terms.isEmpty()) {
      String completed = (topic + original).trim();
      return new ResolvedQuestion(original, completed, true, ResolvedQuestion.REASON_ELLIPTICAL);
    }
    return ResolvedQuestion.unchanged(original);
  }

  /** 从历史中取最近一条 USER 消息的主题词。 */
  private String lastTopic(List<QaMessage> history) {
    for (int index = history.size() - 1; index >= 0; index--) {
      QaMessage message = history.get(index);
      if (message == null || !QaMessage.ROLE_USER.equals(message.getRole())) {
        continue;
      }
      String text = message.getResolvedQuestion() != null
          && !message.getResolvedQuestion().isBlank()
              ? message.getResolvedQuestion()
              : message.getOriginalQuestion();
      String topic = firstContentTerm(text);
      if (topic != null) {
        return topic;
      }
    }
    return null;
  }

  /**
   * 取一段文本里最长的内容主题（跳过疑问词/话语词）。
   *
   * <p>关键点：HanLP 会把「数据结构」切成「数据 / 结构」，如果直接取第一个词，
   * 主题就退化成「数据」，下一轮「它有哪些类型」会被改写成「数据有哪些类型」。
   * 因此这里会把相邻内容词拼回去，但<b>只接受在原句里连续出现的拼接</b>——
   * 「张三职称」在原句「张三的职称」里并不连续，不会被误当成主题。
   */
  private String firstContentTerm(String text) {
    List<String> terms = contentTerms(text);
    if (terms.isEmpty()) {
      return null;
    }
    String normalized = queryNormalizer.normalize(text);
    String best = null;
    for (int start = 0; start < terms.size(); start++) {
      StringBuilder builder = new StringBuilder();
      for (int end = start; end < terms.size() && end < start + 3; end++) {
        builder.append(terms.get(end));
        String candidate = builder.toString();
        if (candidate.length() > MAX_TOPIC_LENGTH) {
          break;
        }
        if (candidate.length() >= 2 && normalized.contains(candidate)
            && (best == null || candidate.length() > best.length())) {
          best = candidate;
        }
      }
    }
    return best;
  }

  /** 归一化后的内容词（去掉疑问词、话语词与单字）。 */
  private List<String> contentTerms(String text) {
    List<String> result = new ArrayList<>();
    if (text == null || text.isBlank()) {
      return result;
    }
    String[] raw;
    try {
      raw = tokenizerService.segment(text);
    } catch (RuntimeException e) {
      // 分词不可用时不改写：宁可沿用原问题，也不能凭空补一个错误的主题。
      return result;
    }
    for (String term : queryNormalizer.terms(raw)) {
      if (term.length() >= 2 && !NON_CONTENT_WORDS.contains(term)) {
        result.add(term);
      }
    }
    return result;
  }

  /**
   * 找到第一个「独立成词」的代词，返回 {@code [起始下标, 长度]}。
   *
   * <p>中文没有空格分词边界，这里用可解释的上下文规则排除固定搭配：
   * <ul>
   *   <li>{@code 该}：前面是汉字时多半是「应该/活该/本该」，不是代词；</li>
   *   <li>{@code 其}：后接 他/它/中/余/次/实/间，或前接 尤/极/及/与/何 时，
   *       属于「其他/其中/其余/其实/尤其/极其/及其/与其」，不是代词；</li>
   *   <li>{@code 他/它}：前接 {@code 其} 时属于「其他/其它」，不是代词；</li>
   *   <li>单字代词两侧不能紧邻英文字母或数字（避免误伤代码/编号）。</li>
   * </ul>
   * 只替换第一个命中的代词，其余保持原样，避免一次改写多处造成语义漂移。
   */
  private int[] firstStandalonePronoun(String text) {
    for (String pronoun : PRONOUNS) {
      int from = 0;
      while (from <= text.length() - pronoun.length()) {
        int index = text.indexOf(pronoun, from);
        if (index < 0) {
          break;
        }
        if (isStandalonePronoun(text, index, pronoun)) {
          return new int[] {index, pronoun.length()};
        }
        from = index + 1;
      }
    }
    return null;
  }

  private boolean isStandalonePronoun(String text, int index, String pronoun) {
    char before = index > 0 ? text.charAt(index - 1) : '\0';
    int end = index + pronoun.length();
    char after = end < text.length() ? text.charAt(end) : '\0';

    if ("该".equals(pronoun) && isHan(before)) {
      return false;
    }
    if ("其".equals(pronoun)) {
      if ("他它中余次实间".indexOf(after) >= 0) {
        return false;
      }
      if ("尤极及与何任".indexOf(before) >= 0) {
        return false;
      }
    }
    if (("他".equals(pronoun) || "它".equals(pronoun)) && before == '其') {
      return false;
    }
    if (pronoun.length() == 1 && (isLatinOrDigit(before) || isLatinOrDigit(after))) {
      return false;
    }
    return true;
  }

  private boolean isHan(char value) {
    return Character.UnicodeScript.of(value) == Character.UnicodeScript.HAN;
  }

  private boolean isLatinOrDigit(char value) {
    return (value >= 'a' && value <= 'z') || (value >= 'A' && value <= 'Z')
        || (value >= '0' && value <= '9');
  }

  /**
   * 按条数与字数裁剪历史（保留最近的）。
   *
   * @param history 历史消息（正序）
   * @return 裁剪后的历史（仍为正序）
   */
  public List<QaMessage> trim(List<QaMessage> history) {
    if (history == null || history.isEmpty()) {
      return List.of();
    }
    List<QaMessage> recent = new ArrayList<>();
    int chars = 0;
    for (int index = history.size() - 1; index >= 0; index--) {
      QaMessage message = history.get(index);
      if (message == null || recent.size() >= MAX_CONTEXT_MESSAGES) {
        break;
      }
      int length = length(message.getOriginalQuestion()) + length(message.getAnswer());
      if (chars + length > MAX_CONTEXT_CHARS && !recent.isEmpty()) {
        break;
      }
      chars += length;
      recent.add(0, message);
    }
    return recent;
  }

  private int length(String text) {
    return text == null ? 0 : text.length();
  }
}
