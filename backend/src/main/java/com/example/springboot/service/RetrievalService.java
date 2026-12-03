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
import java.util.List;
import java.util.Map;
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

  /** 单轮响应最多返回的证据条数。 */
  private static final int MAX_EVIDENCE = 8;

  /** 由图谱证据直接组织答案时最多拼接几条，避免拼出冗长散文。 */
  private static final int MAX_GRAPH_ANSWER_PARTS = 3;

  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

  private final WeChatReplyMapper weChatReplyMapper;
  private final GraphEvidenceService graphEvidenceService;
  private final TokenizerService tokenizerService;

  public RetrievalService(WeChatReplyMapper weChatReplyMapper,
      GraphEvidenceService graphEvidenceService,
      TokenizerService tokenizerService) {
    this.weChatReplyMapper = weChatReplyMapper;
    this.graphEvidenceService = graphEvidenceService;
    this.tokenizerService = tokenizerService;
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
    String[] terms = null;
    try {
      terms = tokenizerService.segment(question);
    } catch (RuntimeException e) {
      log.warn("[检索] 分词失败，模板与图谱检索将不可用：{}", e.getClass().getSimpleName());
    }

    // 2) FAQ 精确匹配
    retrieveFaq(question, collected, result);

    // 3) 问题模板加权匹配
    retrieveTemplate(terms, collected, result);

    // 4) 图谱一跳关系
    retrieveGraph(terms, collected, result);

    // 5) 去重、排序、限量后回填
    List<Evidence> finalEvidence = dedupAndLimit(collected);
    for (Evidence evidence : finalEvidence) {
      evidence.setRetrievedAt(retrievedAt);
      if (evidence.getEvidenceId() == null) {
        evidence.setEvidenceId(buildEvidenceId(evidence));
      }
    }
    result.setEvidence(finalEvidence);

    // 6) 只有图谱证据时，用真实三元组原文组织 DIRECT 答案（不调用模型）
    if (!result.hasDirectAnswer()) {
      String graphAnswer = composeGraphAnswer(finalEvidence);
      if (graphAnswer != null) {
        result.setDirectAnswer(graphAnswer);
        result.setAnswerSourceType(SOURCE_GRAPH);
      }
    }
    return result;
  }

  private void retrieveFaq(String question, List<Evidence> collected, RetrievalResult result) {
    Question faq;
    try {
      faq = weChatReplyMapper.findActiveQuestionByExact(question);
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
    evidence.setRetrievalMethod("MYSQL_FAQ_EXACT");
    evidence.setSourceVersion(null);
    evidence.setSourceSnapshot(faq.getQuestion());
    collected.add(evidence);

    result.getSources().add(
        new RetrievalSource(SOURCE_FAQ, SourceStatus.OK, 1, "命中标准答案"));
    result.setDirectAnswer(evidence.getContent());
    result.setAnswerSourceType(SOURCE_FAQ);
  }

  private void retrieveTemplate(String[] terms, List<Evidence> collected, RetrievalResult result) {
    if (terms == null) {
      result.getSources().add(RetrievalSource.failed(SOURCE_TEMPLATE, "分词不可用，模板匹配未执行"));
      return;
    }
    try {
      List<QuestionTemplate> templates = weChatReplyMapper.findActiveTemplates(MAX_TEMPLATES);
      QuestionTemplate best = null;
      double bestWeight = 0;
      for (QuestionTemplate template : templates) {
        double weight = scoreTemplate(template, terms);
        if (weight > bestWeight) {
          bestWeight = weight;
          best = template;
        }
      }
      if (best == null || bestWeight < TEMPLATE_MATCH_THRESHOLD) {
        result.getSources().add(RetrievalSource.empty(SOURCE_TEMPLATE, "没有达到命中阈值的模板"));
        return;
      }
      Question question = weChatReplyMapper.findActiveQuestionById(best.getId());
      if (question == null || isBlank(question.getAnswer())) {
        // 模板指向的问题已停用或无答案：不算命中，也不返回空答案。
        result.getSources().add(RetrievalSource.empty(SOURCE_TEMPLATE, "命中的模板没有有效答案"));
        return;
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
      if (!result.hasDirectAnswer()) {
        result.setDirectAnswer(evidence.getContent());
        result.setAnswerSourceType(SOURCE_TEMPLATE);
      }
    } catch (RuntimeException e) {
      log.warn("[检索] 模板查询失败：{}", e.getClass().getSimpleName());
      result.getSources().add(RetrievalSource.failed(SOURCE_TEMPLATE, "问题模板查询失败"));
    }
  }

  private void retrieveGraph(String[] terms, List<Evidence> collected, RetrievalResult result) {
    if (terms == null) {
      result.getSources().add(RetrievalSource.failed(SOURCE_GRAPH, "分词不可用，图谱检索未执行"));
      return;
    }
    try {
      List<Evidence> graphEvidence = graphEvidenceService.retrieve(terms);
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

  /**
   * 模板加权打分：与既有实现同一套规则（{@code #} 分项、{@code _} 分「词_权重」、命中累加），
   * 差别只在于对脏数据做防御：缺权重段、权重非数字一律跳过该分项，不让整轮问答因一条坏模板崩掉。
   */
  private double scoreTemplate(QuestionTemplate template, String[] terms) {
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
      for (String term : terms) {
        if (split[0].equals(term)) {
          weight += itemWeight;
        }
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
