package com.example.springboot.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 检索查询归一化与词表对齐（M1）。
 *
 * <p>要解决的问题：HanLP 对复合词的切分粒度与知识库词表不一致，导致纯词法匹配漏检：
 * <ul>
 *   <li>「数据结构」被切成 {@code 数据 / 结构}，而模板词表里是 {@code 数据结构_0.5}；</li>
 *   <li>「软件工程」被切成单个 {@code 软件工程}，而模板词表里是 {@code 软件_0.4#工程_0.4}。</li>
 * </ul>
 * 本类只做三件事，且全部是<b>确定性规则</b>，不引入任何模型或外部依赖：
 * <ol>
 *   <li><b>字符归一化</b>：全角转半角、去空白、去标点（问号、逗号等不承载语义）；</li>
 *   <li><b>领域同义词归一</b>：只把「与真实知识库用词不一致的常见说法」映射到知识库用词
 *       （例如 属于/归属 → 所属，包括/包含 → 组成，职位/头衔 → 职称）。
 *       映射表刻意保持很小：每新增一条都必须能指出它对应哪条真实模板词或关系类型；</li>
 *   <li><b>词表对齐匹配</b>：判断一个知识库词（模板词 / 关系词）是否被本次分词覆盖，
 *       支持「相邻词拼接」与「复合词拆解」两种对齐方式。</li>
 * </ol>
 *
 * <p><b>为什么不直接改 {@link TokenizerService#segment(String)}</b>：该方法同时服务旧
 * {@code /apart} 链路（Neo4j 关系按 {@code type(r)} 精确匹配），改变其输出会改变旧接口行为。
 * 因此归一化只在新问答链路（{@link RetrievalService}、{@link GraphEvidenceService}）内生效，
 * 旧链路输出保持逐字不变。
 *
 * <p><b>误召回防护</b>：对齐只接受三种「可解释」的匹配，绝不使用编辑距离或模糊相似度：
 * <ul>
 *   <li>词与某个分词结果完全相同；</li>
 *   <li>词恰好等于 2~3 个相邻分词的拼接（例如 数据+结构 = 数据结构）；</li>
 *   <li>某个分词能<b>被完整拆解</b>成 2~3 个知识库词，且目标词是其中之一
 *       （例如 软件工程 = 软件+工程，两段都在模板词表内）。</li>
 * </ul>
 * 因此「计算机学院」不会被当成「计算机」，因为「学院」不是模板词表内的词；
 * 「今天天气」也不会命中任何模板词。
 */
@Service
public class QueryNormalizer {

  /** 单轮参与匹配的最大词数，避免长问题把查询放大。 */
  public static final int MAX_TERMS = 12;

  /** 复合词拆解允许的最大段数。 */
  private static final int MAX_DECOMPOSE_PIECES = 3;

  /** 参与拆解的最大词长，超过则视为普通长词，不做拆解。 */
  private static final int MAX_DECOMPOSE_LENGTH = 8;

  /** 相邻分词拼接允许的最大词数。 */
  private static final int MAX_JOIN_TERMS = 3;

  /** 领域同义词 → 知识库用词。每条都对应真实模板词或真实关系类型。 */
  private static final Map<String, String> DOMAIN_SYNONYMS = Map.ofEntries(
      // 真实关系类型：职称（张三-[职称]->教授）
      Map.entry("职位", "职称"),
      Map.entry("头衔", "职称"),
      Map.entry("岗位", "职称"),
      // 真实关系类型：所属（张三-[所属]->计算机学院）
      Map.entry("属于", "所属"),
      Map.entry("归属", "所属"),
      Map.entry("隶属", "所属"),
      // 真实模板词：组成（计算机_0.4#组成_0.3#什么_0.1）
      Map.entry("构成", "组成"),
      Map.entry("包括", "组成"),
      Map.entry("包含", "组成"),
      Map.entry("含有", "组成"));

  /**
   * 问法短语 → 关系类型（<b>只用于图谱关系召回</b>）。
   *
   * <p>为什么需要它：{@link #DOMAIN_SYNONYMS} 是<b>词级</b>映射，而「他在哪个学院」里的
   * 「在」是单字，已被 {@link #canonical} 当停用词丢弃，词级映射永远看不到它，
   * 于是问题命中实体「张三」却匹配不到关系类型「所属」，最终被证据闸门判为证据不足。
   *
   * <p>三条硬约束：
   * <ol>
   *   <li>每条都必须指向<b>真实存在的关系类型</b>，不允许凭空造关系；</li>
   *   <li>只承认「在 + 疑问词」这种明确的问位说法，不把孤立的「在」当地址关系
   *       （否则「图书馆在哪」会被错误地当成「所属」查询，虽然图谱里查不到，
   *       但语义先错了）；</li>
   *   <li><b>只在</b> {@link RetrievalService} 调用图谱检索时追加，不进入
   *       {@link #terms} 的输出，因此不会改变 FAQ / 模板的加权打分与既有召回率。</li>
   * </ol>
   */
  private static final Map<String, String> RELATION_PHRASE_HINTS = Map.ofEntries(
      // 真实关系类型：所属（张三-[所属]->计算机学院）
      Map.entry("在哪个", "所属"),
      Map.entry("在什么", "所属"),
      Map.entry("在哪", "所属"));


  /**
   * 归一化后仍保留的单字词。
   *
   * <p>其余单字（的/是/有/由/在/和/了/吗/呢/啥…）一律丢弃：它们不承载检索语义，
   * 却会在模板加权里制造噪声。真实模板词与关系词均为两字及以上，因此不影响召回。
   */
  private static final Set<String> KEEP_SINGLE_CHARS = Set.of("图", "树", "栈", "队");

  /**
   * 归一化文本：全角转半角、去空白、去标点。
   *
   * @param text 原始文本，可为 null
   * @return 归一化结果，永不为 null
   */
  public String normalize(String text) {
    if (text == null) {
      return "";
    }
    StringBuilder builder = new StringBuilder(text.length());
    for (int index = 0; index < text.length(); index++) {
      char ch = text.charAt(index);
      // 全角 ASCII（！到 ～）转半角；全角空格直接丢弃。
      if (ch >= '\uFF01' && ch <= '\uFF5E') {
        ch = (char) (ch - 0xFEE0);
      }
      if (ch == '\u3000' || Character.isWhitespace(ch)) {
        continue;
      }
      if (isPunctuation(ch)) {
        continue;
      }
      builder.append(ch);
    }
    return builder.toString();
  }

  /**
   * 把分词结果转成用于匹配的词列表：归一化、去停用词、同义词归一、去重保序。
   *
   * @param tokens 分词结果，可为 null
   * @return 词列表，永不为 null
   */
  public List<String> terms(String[] tokens) {
    Set<String> result = new LinkedHashSet<>();
    if (tokens == null) {
      return new ArrayList<>();
    }
    for (String token : tokens) {
      String term = canonical(token);
      if (term == null) {
        continue;
      }
      result.add(term);
      if (result.size() >= MAX_TERMS) {
        break;
      }
    }
    return new ArrayList<>(result);
  }

  /**
   * 单个词归一化。
   *
   * @param token 原始词，可为 null
   * @return 归一化后的词；纯标点、空白、停用词返回 null
   */
  public String canonical(String token) {
    String normalized = normalize(token);
    if (normalized.isEmpty()) {
      return null;
    }
    if (normalized.length() == 1 && !KEEP_SINGLE_CHARS.contains(normalized)) {
      return null;
    }
    String mapped = DOMAIN_SYNONYMS.get(normalized);
    return mapped == null ? normalized : mapped;
  }

  /**
   * 从整句里识别「只表达问位、不带关系词」的说法，补出对应的关系类型。
   *
   * <p>例如「他在哪个学院」→ {@code ["所属"]}：单字「在」在分词归一化时已被丢弃，
   * 词级同义词表无法覆盖，只能按整句短语补。<b>调用方必须只把它用于图谱关系召回</b>，
   * 不要混进 {@link #terms} 的结果，否则会改变 FAQ / 模板的打分口径。
   *
   * @param question 原始问题，可为 null
   * @return 补出的关系类型（去重保序）；没有命中返回空列表，永不为 null
   */
  public List<String> relationHints(String question) {
    Set<String> hints = new LinkedHashSet<>();
    String normalized = normalize(question);
    if (normalized.isEmpty()) {
      return new ArrayList<>();
    }
    for (Map.Entry<String, String> entry : RELATION_PHRASE_HINTS.entrySet()) {
      if (normalized.contains(entry.getKey())) {
        hints.add(entry.getValue());
      }
    }
    return new ArrayList<>(hints);
  }

  /**
   * 判断知识库词 {@code word} 是否被本次分词覆盖。
   *
   * @param word       知识库词（模板词或关系词），已归一化
   * @param terms      归一化后的分词列表
   * @param vocabulary 知识库词表（模板词或关系词的全体），用于复合词拆解
   * @return 是否匹配
   */
  public boolean matches(String word, List<String> terms, Set<String> vocabulary) {
    if (word == null || word.isEmpty() || terms == null || terms.isEmpty()) {
      return false;
    }
    // 1) 完全一致（与旧实现同一规则，保持兼容）。
    if (terms.contains(word)) {
      return true;
    }
    // 2) 相邻词拼接恰好等于知识库词（数据结构 = 数据 + 结构）。
    if (matchesJoinedSpan(word, terms)) {
      return true;
    }
    // 3) 某个分词可被完整拆解为知识库词，且包含目标词（软件工程 = 软件 + 工程）。
    for (String term : terms) {
      if (term.length() <= word.length() || term.length() > MAX_DECOMPOSE_LENGTH) {
        continue;
      }
      List<String> pieces = decompose(term, vocabulary);
      if (pieces != null && pieces.contains(word)) {
        return true;
      }
    }
    return false;
  }

  /**
   * 生成实体候选短语：原词 + 相邻 2~3 个分词拼接（例如 计算机 + 学院 = 计算机学院）。
   *
   * <p>用于图谱实体识别：HanLP 会把「计算机学院」切成「计算机 / 学院」，
   * 而图谱节点名是完整短语，必须先拼回完整短语才可能精确命中。
   * 结果按长度降序，保证「计算机学院」优先于「计算机」被匹配到。
   *
   * @param terms 归一化后的分词
   * @return 候选短语（去重、长度 ≤ 12、最多 {@value #MAX_TERMS} 条）
   */
  public List<String> candidatePhrases(List<String> terms) {
    Set<String> phrases = new LinkedHashSet<>();
    if (terms == null || terms.isEmpty()) {
      return new ArrayList<>();
    }
    for (int start = 0; start < terms.size(); start++) {
      StringBuilder builder = new StringBuilder();
      for (int end = start; end < terms.size() && end < start + MAX_JOIN_TERMS; end++) {
        builder.append(terms.get(end));
        if (builder.length() > 12) {
          break;
        }
        phrases.add(builder.toString());
      }
    }
    List<String> result = new ArrayList<>(phrases);
    // 稳定排序：长的优先（计算机学院 > 计算机），同长度保持出现顺序。
    result.sort((left, right) -> Integer.compare(right.length(), left.length()));
    return result.size() > MAX_TERMS ? new ArrayList<>(result.subList(0, MAX_TERMS)) : result;
  }

  /** 相邻 2~3 个分词拼接后是否恰好等于目标词。 */
  private boolean matchesJoinedSpan(String word, List<String> terms) {
    for (int start = 0; start < terms.size(); start++) {
      StringBuilder builder = new StringBuilder();
      for (int end = start; end < terms.size() && end < start + MAX_JOIN_TERMS; end++) {
        builder.append(terms.get(end));
        if (builder.length() > word.length()) {
          break;
        }
        if (builder.length() == word.length() && builder.toString().equals(word)) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * 把复合词拆解为知识库词序列（每段至少 2 字，最多 {@value #MAX_DECOMPOSE_PIECES} 段）。
   *
   * <p>采用回溯搜索而非贪心：贪心会在「软件工程」这类词上先取「软件」再卡住，
   * 而回溯能稳定得到 [软件, 工程]。词长上限很小（≤8），搜索空间可忽略。
   *
   * @return 拆解结果；无法完整拆解时返回 null
   */
  private List<String> decompose(String word, Set<String> vocabulary) {
    if (vocabulary == null || vocabulary.isEmpty()) {
      return null;
    }
    List<String> path = new ArrayList<>();
    return decomposeFrom(word, 0, vocabulary, path) ? path : null;
  }

  private boolean decomposeFrom(String word, int offset, Set<String> vocabulary,
      List<String> path) {
    if (offset == word.length()) {
      return path.size() >= 2 && path.size() <= MAX_DECOMPOSE_PIECES;
    }
    if (path.size() >= MAX_DECOMPOSE_PIECES) {
      return false;
    }
    for (int end = offset + 2; end <= word.length(); end++) {
      String piece = word.substring(offset, end);
      if (!vocabulary.contains(piece)) {
        continue;
      }
      path.add(piece);
      if (decomposeFrom(word, end, vocabulary, path)) {
        return true;
      }
      path.remove(path.size() - 1);
    }
    return false;
  }

  private boolean isPunctuation(char ch) {
    if (Character.isWhitespace(ch)) {
      return true;
    }
    switch (ch) {
      case '。', '，', '、', '；', '：', '？', '！', '“', '”', '‘', '’', '（', '）',
          '《', '》', '【', '】', '…', '—', '～', '·', '.', ',', ';', ':', '?', '!',
          '"', '\'', '(', ')', '[', ']', '{', '}', '<', '>', '/', '\\', '|', '-', '_',
          '=', '+', '*', '&', '%', '$', '#', '@', '^', '~', '`' -> {
        return true;
      }
      default -> {
        return false;
      }
    }
  }
}
