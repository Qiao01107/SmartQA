package com.example.springboot.service;

import com.example.springboot.dao.WeChatReplyMapper;
import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.RetrievalResult;
import com.example.springboot.dto.RetrievalSource;
import com.example.springboot.dto.SourceStatus;
import com.example.springboot.entity.Question;
import com.example.springboot.entity.QuestionTemplate;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 统一检索服务：聚合 FAQ、问题模板、Neo4j 图谱三个既有知识源。
 *
 * <p>三条硬规则：
 * <ol>
 *   <li><b>单源失败不中断其它源</b>：每个来源独立 try/catch，独立记录 OK/EMPTY/FAILED，
 *       任一来源抛错都不会让整轮问答直接失败；</li>
 *   <li><b>EMPTY 与 FAILED 严格区分</b>：查询成功但没命中记 EMPTY（真的没有知识），
 *       查询抛错记 FAILED（知识可用性未知），后者绝不能被上层当成「知识库无答案」；</li>
 *   <li><b>证据必须真实</b>：sourceId 一律取自真实记录（question.id、questionId+模板指纹、
 *       图谱 bid/elementId），不生成任何冒充业务主键的值；无真实召回分数时 score 留空。</li>
 * </ol>
 *
 * <p>本阶段不接入文档切片、向量召回与大模型；只复用既有 Mapper 与图谱，
 * 且不调用旧 {@code /apart} 取字符串（那样拿不到来源，无法构造证据）。
 */
@Service
public class RetrievalService {

  private static final Logger log = LoggerFactory.getLogger(RetrievalService.class);

  /** 标准问题库。 */
  public static final String SOURCE_FAQ = "FAQ";

  /** 问题模板库。 */
  public static final String SOURCE_TEMPLATE = "TEMPLATE";

  /** 知识图谱。 */
  public static final String SOURCE_GRAPH = "GRAPH";

  /** 与既有传统问答保持一致的模板命中阈值，不擅自调整。 */
  private static final double TEMPLATE_MATCH_THRESHOLD = 0.6;

  /** 单次模板检索的最大候选行数（旧实现是整表读，这里加显式上限）。 */
  private static final int MAX_TEMPLATES = 500;

  /** 归一化精确匹配时最多扫描的有效 FAQ 条数。 */
  private static final int MAX_FAQ_SCAN = 500;

  /** 单轮响应最多返回的证据条数。 */
  private static final int MAX_EVIDENCE = 8;

  /** 由图谱证据直接组织答案时最多拼接几条，避免拼出冗长散文。 */
  private static final int MAX_GRAPH_ANSWER_PARTS = 3;

  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

  /** 图谱证据快照格式：(主语)-[关系/属性]->(宾语)，用于判定该证据对应哪个方面。 */
  private static final Pattern GRAPH_SNAPSHOT =
      Pattern.compile("^\\(([^)]+)\\)-\\[([^\\]]+)]->\\(([^)]+)\\)$");

  private final WeChatReplyMapper weChatReplyMapper;
  private final GraphEvidenceService graphEvidenceService;
  private final TokenizerService tokenizerService;
  private final QueryNormalizer queryNormalizer;
  private final IntentService intentService;

  public RetrievalService(WeChatReplyMapper weChatReplyMapper,
      GraphEvidenceService graphEvidenceService,
      TokenizerService tokenizerService,
      QueryNormalizer queryNormalizer,
      IntentService intentService) {
    this.weChatReplyMapper = weChatReplyMapper;
    this.graphEvidenceService = graphEvidenceService;
    this.tokenizerService = tokenizerService;
    this.queryNormalizer = queryNormalizer;
    this.intentService = intentService;
  }

  /**
   * 执行一次完整检索。
   *
   * @param question 已通过校验的问题文本
   * @return 结构化检索结果（真值不为 null）
   */
  public RetrievalResult retrieve(String question) {
    String retrievedAt = OffsetDateTime.now(ZONE).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    RetrievalResult result = new RetrievalResult();
    List<Evidence> collected = new ArrayList<>();

    // 1) 分词：模板匹配与图谱检索都依赖它；失败时这两源记为 FAILED，FAQ 精确匹配仍可继续。
    String[] rawTerms = null;
    List<String> terms = List.of();
    try {
      rawTerms = tokenizerService.segment(question);
      // M1：归一化（去标点/全角转半角/领域同义词）后再匹配，解决复合词粒度不一致导致的漏检。
      // 注意：这里只影响新问答链路，TokenizerService 对旧 /apart 链路的输出保持不变。
      terms = queryNormalizer.terms(rawTerms);
    } catch (RuntimeException e) {
      log.warn("[检索] 分词失败，模板与图谱检索将不可用：{}", e.getClass().getSimpleName());
    }


    // 2) FAQ 精确匹配（原文优先；原文未命中且归一化后不同时，再做一次归一化精确匹配）
    retrieveFaq(question, collected, result);
    // 3) 问题模板加权匹配（只产出证据，不写 directAnswer，理由见 retrieveTemplate 内的说明）
    String templateQuestion = retrieveTemplate(terms, collected, result);

    // 4) 图谱一跳关系 + 实体自身属性
    //    只给图谱补「问位说法 → 关系类型」（例如 他在哪个学院 → 所属），
    //    模板加权打分仍用未追加的 terms，避免改变既有召回率口径。
    retrieveGraph(question, withRelationHints(terms, question), collected, result);

    // 5) 识别问题所问的方面，再据此过滤答非所问的证据。
    //    顺序：问题里明确点到的图谱关系（如「张三的职称」）优先；
    //    没有点名时才看问法线索（概念/特点/所属…）。这样「…是什么」不会盖掉关系名本身。
    String explicitFacet = explicitFacet(collected, terms);
    result.setAskedFacet(explicitFacet != null ? explicitFacet : intentService.detectFacet(question));
    List<Evidence> facetFiltered =
        filterByFacet(collected, result.getAskedFacet(), templateQuestion);

    // 6) 去重、排序、限量后回填
    List<Evidence> finalEvidence = dedupAndLimit(facetFiltered);
    for (Evidence evidence : finalEvidence) {
      evidence.setRetrievedAt(retrievedAt);
      if (evidence.getEvidenceId() == null) {
        evidence.setEvidenceId(buildEvidenceId(evidence));
      }
    }
    result.setEvidence(finalEvidence);

    // 7) 直答只可能来自「过滤后仍存活」的证据：FAQ 精确命中，或图谱事实原文
    applyDirectAnswer(result, finalEvidence);

    // 8) 一无所获时准备兜底上下文：该实体到底收录了哪些方面、可以怎么问（都由图谱当前内容决定）
    if (finalEvidence.isEmpty()) {
      fillFallbackContext(result, terms);
    }
    return result;
  }

  /**
   * 按「所问方面」过滤证据。
   *
   * <p>规则（{@code facet} 为空表示问题没有限定方面，原样返回）：
   * <ul>
   *   <li>图谱证据：三元组/属性的方面必须与所问方面一致；</li>
   *   <li>FAQ 证据：用它自己绑定的问句判断方面，「问定义」的 FAQ 不会被拿去答「特点」；</li>
   *   <li>模板证据：模板文本只有词权重，没有问法语义，问具体方面时一律不采用。</li>
   * </ul>
   */
  private List<Evidence> filterByFacet(List<Evidence> collected, String facet,
      String templateQuestion) {
    if (facet == null || facet.isBlank()) {
      return collected;
    }
    List<Evidence> kept = new ArrayList<>();
    for (Evidence evidence : collected) {
      String evidenceFacet = evidenceFacet(evidence, templateQuestion);
      // 只丢弃「能证明是在答另一个方面」的证据；方面未知（元数据缺失）时保守保留，
      // 避免因缺快照/三元组把本该可用的证据悄悄丢掉。
      if (evidenceFacet == null || facet.equals(evidenceFacet)) {
        kept.add(evidence);
      }
    }
    return kept;
  }

  /** 证据自身对应的方面：图谱取关系名/属性名，FAQ/模板取它绑定的问句所问的方面。 */
  private String evidenceFacet(Evidence evidence, String templateQuestion) {
    if (evidence == null) {
      return null;
    }
    if (SOURCE_GRAPH.equals(evidence.getSourceType())) {
      return graphRelation(evidence);
    }
    if (SOURCE_FAQ.equals(evidence.getSourceType())) {
      return intentService.detectFacet(evidence.getSourceSnapshot());
    }
    if (SOURCE_TEMPLATE.equals(evidence.getSourceType())) {
      // 模板证据必须用它绑定的「标准问法」判方面，而不是模板的词权重串：
      // 「什么是软件工程」这条问法不会因为模板里出现「软件/工程」就变成「特点」。
      return intentService.detectFacet(templateQuestion);
    }
    return null;
  }

  /**
   * 问题里明确点到、且图谱确实返回了的关系名（例如「张三的职称是什么」中的「职称」）。
   *
   * <p>为什么要它优先：这类问题已经用关系词限定了方面，再用「是什么」把它判成概念问题，
   * 就会把「张三—职称」这条真实事实过滤掉，反而答不出东西。
   */
  private String explicitFacet(List<Evidence> collected, List<String> terms) {
    if (terms == null || terms.isEmpty()) {
      return null;
    }
    for (Evidence evidence : collected) {
      if (!SOURCE_GRAPH.equals(evidence.getSourceType())) {
        continue;
      }
      String relation = graphRelation(evidence);
      if (relation != null && terms.contains(relation)) {
        return relation;
      }
    }
    return null;
  }

  /** 读取图谱证据的关系名/属性名：优先结构化三元组，其次快照。 */
  private String graphRelation(Evidence evidence) {
    if (evidence.getTriple() != null && !isBlank(evidence.getTriple().getRelation())) {
      return evidence.getTriple().getRelation().trim();
    }
    String snapshot = evidence.getSourceSnapshot();
    if (snapshot == null) {
      return null;
    }
    Matcher matcher = GRAPH_SNAPSHOT.matcher(snapshot.trim());
    return matcher.matches() ? matcher.group(2).trim() : null;
  }

  /**
   * 确定本轮直答：FAQ 精确命中优先，其次图谱事实原文。
   *
   * <p>必须在方面过滤之后进行——否则被过滤掉的证据仍会留下答案，
   * 「问特点」就又能拿到被挡下的定义。
   */
  private void applyDirectAnswer(RetrievalResult result, List<Evidence> evidence) {
    for (Evidence item : evidence) {
      if (SOURCE_FAQ.equals(item.getSourceType()) && !isBlank(item.getContent())) {
        result.setDirectAnswer(item.getContent());
        result.setAnswerSourceType(SOURCE_FAQ);
        return;
      }
    }
    String graphAnswer = composeGraphAnswer(evidence);
    if (graphAnswer != null) {
      result.setDirectAnswer(graphAnswer);
      result.setAnswerSourceType(SOURCE_GRAPH);
    }
  }

  /** 兜底上下文：告诉用户知识库实际收录了什么，避免把「没这个方面」说成「什么都不知道」。 */
  private void fillFallbackContext(RetrievalResult result, List<String> terms) {
    try {
      String entity = graphEvidenceService.resolveEntityName(terms);
      result.setResolvedEntity(entity);
      List<String> examples = new ArrayList<>();
      if (entity != null) {
        List<String> facets = graphEvidenceService.facetsOf(entity);
        result.setAvailableFacets(facets);
        // 先用「这个实体自己」的方面发问，用户下一句可以直接改问法，而不是跳到无关实体上。
        for (String facet : facets) {
          examples.add(entity + "的" + facet + "是什么");
          if (examples.size() >= 3) {
            break;
          }
        }
      }
      for (String example : graphEvidenceService.examples(3)) {
        if (examples.size() >= 3) {
          break;
        }
        if (!examples.contains(example)) {
          examples.add(example);
        }
      }
      result.setExampleQuestions(examples);
    } catch (RuntimeException e) {
      log.warn("[检索] 兜底上下文生成失败，按通用提示处理：{}", e.getClass().getSimpleName());
    }
  }

  private void retrieveFaq(String question, List<Evidence> collected, RetrievalResult result) {
    Question faq;
    String method = "MYSQL_FAQ_EXACT";
    try {
      faq = weChatReplyMapper.findActiveQuestionByExact(question);
      if (faq == null) {
        // M1：标点/全角差异（例如「计算机由什么组成？」）不应导致 FAQ 精确失配。
        // 只在归一化后文本与原问题不同时才扫描，避免每次未命中都做一次全表比对。
        String normalized = queryNormalizer.normalize(question);
        if (!normalized.equals(question)) {
          faq = findNormalizedExact(normalized);
          method = "MYSQL_FAQ_NORMALIZED_EXACT";
        }
      }
    } catch (RuntimeException e) {
      // 不把异常伪装成「没有知识」：记 FAILED，由上层决定 ERROR。
      log.warn("[检索] FAQ 查询失败：{}", e.getClass().getSimpleName());
      result.getSources().add(RetrievalSource.failed(SOURCE_FAQ, "标准问题库查询失败"));
      return;
    }
    if (faq == null) {
      result.getSources().add(RetrievalSource.empty(SOURCE_FAQ, "标准问题库无精确匹配"));
      return;
    }
    if (isBlank(faq.getAnswer())) {
      // 防御性判断：SQL 已过滤空答案，此处再守一道，避免把空答案当命中。
      result.getSources().add(RetrievalSource.empty(SOURCE_FAQ, "命中的标准问题没有有效答案"));
      return;
    }
    Evidence evidence = new Evidence();
    evidence.setSourceType(SOURCE_FAQ);
    evidence.setSourceId(String.valueOf(faq.getId()));
    evidence.setContent(faq.getAnswer().trim());
    // 精确匹配的召回分数是确定的 1.0（完全相等），可用于排序，不代表答案正确概率。
    evidence.setScore(1.0d);
    evidence.setRetrievalMethod(method);
    evidence.setSourceVersion(null);
    evidence.setSourceSnapshot(faq.getQuestion());
    collected.add(evidence);

    result.getSources().add(
        new RetrievalSource(SOURCE_FAQ, SourceStatus.OK, 1, "命中标准答案"));
    // 直答不在这里写：还要经过「方面过滤」，被过滤掉的 FAQ 不得留下答案。
  }

  /** 在有效 FAQ 中按归一化文本精确匹配（去标点/全角半角差异），仍然要求「完全相等」。 */
  private Question findNormalizedExact(String normalized) {
    if (normalized == null || normalized.isEmpty()) {
      return null;
    }
    List<Question> candidates = weChatReplyMapper.findActiveQuestions(MAX_FAQ_SCAN);
    for (Question candidate : candidates) {
      if (candidate == null || candidate.getQuestion() == null) {
        continue;
      }
      if (normalized.equals(queryNormalizer.normalize(candidate.getQuestion()))) {
        return candidate;
      }
    }
    return null;
  }

  /**
   * 模板加权匹配：<b>只召回证据，从不写 directAnswer</b>。
   *
   * <p>语义边界：模板命中意味着「用户问法与某条标准问法词覆盖相近」，不等于「问的是同一件事」。
   * 因此命中结果交给上层（证据门禁 → 生成/降级）使用，不参与「谁先占到直答」的竞争。
   * 需要直接给出答案的场合由 FAQ 精确命中与图谱三元组承担。
   */
  private String retrieveTemplate(List<String> terms, List<Evidence> collected,
      RetrievalResult result) {
    if (terms.isEmpty()) {
      result.getSources().add(RetrievalSource.failed(SOURCE_TEMPLATE, "分词不可用，模板匹配未执行"));
      return null;
    }
    try {
      List<QuestionTemplate> templates = weChatReplyMapper.findActiveTemplates(MAX_TEMPLATES);
      Set<String> vocabulary = templateVocabulary(templates);
      QuestionTemplate best = null;
      double bestWeight = 0;
      for (QuestionTemplate template : templates) {
        double weight = scoreTemplate(template, terms, vocabulary);
        if (weight > bestWeight) {
          bestWeight = weight;
          best = template;
        }
      }
      if (best == null || bestWeight < TEMPLATE_MATCH_THRESHOLD) {
        result.getSources().add(RetrievalSource.empty(SOURCE_TEMPLATE, "没有达到命中阈值的模板"));
        return null;
      }
      Question question = weChatReplyMapper.findActiveQuestionById(best.getId());
      if (question == null || isBlank(question.getAnswer())) {
        // 模板指向的问题已停用或无答案：不算命中，也不返回空答案。
        result.getSources().add(RetrievalSource.empty(SOURCE_TEMPLATE, "命中的模板没有有效答案"));
        return null;
      }
      Evidence evidence = new Evidence();
      evidence.setSourceType(SOURCE_TEMPLATE);
      evidence.setSourceId(buildTemplateSourceId(question.getId(), best.getQuestionTemplate()));
      evidence.setContent(question.getAnswer().trim());
      evidence.setScore(bestWeight);
      evidence.setRetrievalMethod("MYSQL_TEMPLATE_WEIGHTED");
      evidence.setSourceVersion(null);
      // 保留实际模板内容快照，便于事后核对「是哪条模板命中的」。
      evidence.setSourceSnapshot(best.getQuestionTemplate());
      collected.add(evidence);

      result.getSources().add(
          new RetrievalSource(SOURCE_TEMPLATE, SourceStatus.OK, 1, "命中问题模板"));
      // 模板命中只产出证据，不再抢占 directAnswer。
      //
      // 为什么：模板打分是「词权重累加」，只能证明用户问法与某条标准问法**词覆盖**相近，
      // 不能证明问句意图相同。例如模板「软件_0.4#工程_0.4」会被「谁开设了软件工程」满分命中，
      // 但它绑定的答案是「软件工程是什么」——一旦让它写 directAnswer，问题就被答成定义，
      // 同一轮检索到的图谱三元组（计算机学院开设软件工程）永远进不了答案。
      // 直答只保留给两种确定性更高的来源：FAQ 精确命中（问句完全相同）与图谱三元组。
      // 返回它绑定的标准问法：上层要用这句话判断模板答的是哪个方面（问定义 ≠ 问特点）。
      return question.getQuestion();
    } catch (RuntimeException e) {
      log.warn("[检索] 模板查询失败：{}", e.getClass().getSimpleName());
      result.getSources().add(RetrievalSource.failed(SOURCE_TEMPLATE, "问题模板查询失败"));
      return null;
    }
  }

  /**
   * 给图谱检索补出整句层面的关系提示词（M1 说法召回）。
   *
   * <p>「他在哪个学院」这类问法里没有出现关系类型「所属」，「在」又被归一化当停用词丢弃，
   * 结果实体命中却匹配不到关系，被证据闸门判成证据不足。这里按问位短语补出关系类型，
   * 只影响图谱检索的词表，不改动 {@code terms} 本身（FAQ / 模板打分口径不变）。
   *
   * @param terms    归一化分词
   * @param question 原始问题
   * @return 追加提示词后的词表；没有提示时原样返回
   */
  private List<String> withRelationHints(List<String> terms, String question) {
    List<String> hints = queryNormalizer.relationHints(question);
    if (hints.isEmpty()) {
      return terms;
    }
    Set<String> merged = new LinkedHashSet<>(terms);
    merged.addAll(hints);
    return new ArrayList<>(merged);
  }

  private void retrieveGraph(String question, List<String> terms, List<Evidence> collected,
      RetrievalResult result) {
    if (terms.isEmpty()) {
      result.getSources().add(RetrievalSource.failed(SOURCE_GRAPH, "分词不可用，图谱检索未执行"));
      return;
    }
    try {
      List<Evidence> graphEvidence = graphEvidenceService.retrieve(terms, question);
      if (graphEvidence == null || graphEvidence.isEmpty()) {
        result.getSources().add(RetrievalSource.empty(SOURCE_GRAPH, "图谱无匹配的关系"));
        return;
      }
      collected.addAll(graphEvidence);
      result.getSources().add(new RetrievalSource(SOURCE_GRAPH, SourceStatus.OK,
          graphEvidence.size(), "命中图谱关系"));
    } catch (RuntimeException e) {
      log.warn("[检索] 图谱查询失败：{}", e.getClass().getSimpleName());
      result.getSources().add(RetrievalSource.failed(SOURCE_GRAPH, "图谱服务不可用"));
    }
  }

  /** 模板词表：所有模板分项的词（去掉 {@code _权重}），用于复合词拆解对齐。 */
  private Set<String> templateVocabulary(List<QuestionTemplate> templates) {
    Set<String> vocabulary = new LinkedHashSet<>();
    for (QuestionTemplate template : templates) {
      if (template == null || isBlank(template.getQuestionTemplate())) {
        continue;
      }
      for (String item : template.getQuestionTemplate().split("#")) {
        String[] split = item.split("_");
        if (split.length < 2) {
          continue;
        }
        String word = queryNormalizer.canonical(split[0]);
        if (word != null) {
          vocabulary.add(word);
        }
      }
    }
    return vocabulary;
  }

  /**
   * 模板加权打分：规则与既有实现一致（{@code #} 分项、{@code _} 分「词_权重」、命中累加、阈值 0.6），
   * 差异只在于「命中」的判定改为词表对齐：
   * <ol>
   *   <li>词与某个分词完全相等（原有规则）；</li>
   *   <li>词等于 2~3 个相邻分词的拼接（数据结构 = 数据 + 结构）；</li>
   *   <li>某个分词可被完整拆解为模板词表内的词，且包含目标词（软件工程 = 软件 + 工程）。</li>
   * </ol>
   * 三条规则都由 {@link QueryNormalizer#matches} 以确定性方式实现，不使用模糊相似度。
   */
  private double scoreTemplate(QuestionTemplate template, List<String> terms,
      Set<String> vocabulary) {
    if (template == null || isBlank(template.getQuestionTemplate())) {
      return 0;
    }
    double weight = 0;
    for (String item : template.getQuestionTemplate().split("#")) {
      String[] split = item.split("_");
      if (split.length < 2) {
        continue;
      }
      double itemWeight;
      try {
        itemWeight = Double.parseDouble(split[1].trim());
      } catch (NumberFormatException e) {
        continue;
      }
      if (Double.isNaN(itemWeight) || Double.isInfinite(itemWeight)) {
        continue;
      }
      String word = queryNormalizer.canonical(split[0]);
      if (word == null) {
        continue;
      }
      if (queryNormalizer.matches(word, terms, vocabulary)) {
        weight += itemWeight;
      }
    }
    return weight;
  }

  /** 同一来源只保留一条；来源类型优先级 FAQ &gt; TEMPLATE &gt; GRAPH，同类内按分数降序。 */
  private List<Evidence> dedupAndLimit(List<Evidence> collected) {
    Map<String, Evidence> unique = new LinkedHashMap<>();
    for (Evidence evidence : collected) {
      if (evidence == null || isBlank(evidence.getContent()) || evidence.getSourceId() == null) {
        continue;
      }
      String key = evidence.getSourceType() + "|" + evidence.getSourceId();
      Evidence existing = unique.get(key);
      if (existing == null || compareScore(evidence.getScore(), existing.getScore()) > 0) {
        unique.put(key, evidence);
      }
    }
    List<Evidence> list = new ArrayList<>(unique.values());
    list.sort((left, right) -> {
      int byType = Integer.compare(typePriority(left.getSourceType()),
          typePriority(right.getSourceType()));
      if (byType != 0) {
        return byType;
      }
      return compareScore(right.getScore(), left.getScore());
    });
    return list.size() > MAX_EVIDENCE ? new ArrayList<>(list.subList(0, MAX_EVIDENCE)) : list;
  }

  private String composeGraphAnswer(List<Evidence> evidence) {
    List<String> parts = new ArrayList<>();
    for (Evidence item : evidence) {
      if (GraphEvidenceService.SOURCE_TYPE.equals(item.getSourceType())
          && !isBlank(item.getContent())) {
        parts.add(item.getContent());
        if (parts.size() >= MAX_GRAPH_ANSWER_PARTS) {
          break;
        }
      }
    }
    if (parts.isEmpty()) {
      return null;
    }
    return String.join("，", parts);
  }

  private int typePriority(String sourceType) {
    if (SOURCE_FAQ.equals(sourceType)) {
      return 0;
    }
    if (SOURCE_TEMPLATE.equals(sourceType)) {
      return 1;
    }
    if (SOURCE_GRAPH.equals(sourceType)) {
      return 2;
    }
    return 3;
  }

  private int compareScore(Double left, Double right) {
    double leftValue = left == null ? Double.NEGATIVE_INFINITY : left;
    double rightValue = right == null ? Double.NEGATIVE_INFINITY : right;
    return Double.compare(leftValue, rightValue);
  }

  /**
   * 模板没有独立主键（{@code question_template.id} 是 question 外键），
   * 因此用「真实 question.id + 模板内容指纹」定位到具体模板，既不编造主键，也能区分同一问题的多条模板。
   */
  private String buildTemplateSourceId(int questionId, String templateText) {
    return questionId + "#" + shortHash(templateText);
  }

  private String buildEvidenceId(Evidence evidence) {
    String seed = evidence.getSourceType() + "|" + evidence.getSourceId() + "|"
        + evidence.getContent();
    return "EV-" + shortHash(seed);
  }

  private static String shortHash(String text) {
    String safe = text == null ? "" : text;
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] bytes = digest.digest(safe.getBytes(StandardCharsets.UTF_8));
      StringBuilder builder = new StringBuilder(16);
      for (int i = 0; i < 8; i++) {
        builder.append(String.format("%02x", bytes[i]));
      }
      return builder.toString();
    } catch (NoSuchAlgorithmException e) {
      // JDK 必然支持 SHA-256；退化为内容哈希仅用于保证 ID 可用。
      return Integer.toUnsignedString(safe.hashCode(), 16);
    }
  }

  private static boolean isBlank(String value) {
    return value == null || value.trim().isEmpty();
  }
}
