package com.example.springboot.service;

import com.example.springboot.entity.RecognizedEntity;
import com.hankcs.hanlp.HanLP;
import com.hankcs.hanlp.seg.common.Term;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.springframework.stereotype.Service;

/**
 * M3 知识图谱问答——实体识别与实体匹配。
 *
 * <p>首版采用轻量方案，不引入向量检索或新的 NLP 模型：直接读取 Neo4j 现有节点，
 * 先对问句做 HanLP 分词，再分别用「分词词项精确命中」和「实体名在问句中子串命中」两种方式
 * 匹配实体；命中结果按实体名长度从长到短排序，避免短名优先覆盖更具体的长实体。
 *
 * <p>识别只负责「问句里涉及哪个图谱实体」，关系查询、证据整理在后续步骤实现；
 * 未命中实体时返回空列表，不允许编造实体。
 */
@Service
public class KgEntityRecognizeService {

  private final Driver driver;

  public KgEntityRecognizeService(Driver driver) {
    this.driver = driver;
  }

  /**
   * 识别问句中涉及的全部图谱实体。
   *
   * @param question 用户原始问句
   * @return 命中的实体列表（按名称长度降序）；问句为空或未命中时返回空列表
   */
  public List<RecognizedEntity> recognize(String question) {
    String q = question == null ? "" : question.trim();
    if (q.isEmpty()) {
      return new ArrayList<>();
    }

    List<RecognizedEntity> candidates = loadGraphEntities();
    Set<String> terms = segmentTerms(q);

    // 长名优先：同一个字命中时，更具体的长实体先入选
    candidates.sort(Comparator.comparingInt(
        (RecognizedEntity e) -> e.getName().length()).reversed());

    Map<String, RecognizedEntity> matched = new LinkedHashMap<>();
    for (RecognizedEntity entity : candidates) {
      String name = entity.getName();
      boolean hit = terms.contains(name) || q.contains(name);
      if (hit) {
        matched.putIfAbsent(name, entity);
      }
    }
    return new ArrayList<>(matched.values());
  }

  /**
   * 取识别结果中优先级最高的一个实体，供后续一跳关系查询使用。
   *
   * @param question 用户原始问句
   * @return 命中的首个实体；未命中返回 {@code null}
   */
  public RecognizedEntity recognizeFirst(String question) {
    List<RecognizedEntity> list = recognize(question);
    return list.isEmpty() ? null : list.get(0);
  }

  /** 从 Neo4j 读取全部带名称的节点，作为实体候选集。 */
  private List<RecognizedEntity> loadGraphEntities() {
    List<RecognizedEntity> entities = new ArrayList<>();
    try (Session session = driver.session()) {
      Result result = session.run(
          "MATCH (n) WHERE n.name IS NOT NULL "
              + "RETURN labels(n) AS labels, n.name AS name, n.bid AS bid");
      while (result.hasNext()) {
        Record record = result.next();
        String name = record.get("name").asString();
        List<String> labels = record.get("labels").asList(value -> value.asString());
        String label = labels.isEmpty() ? "" : labels.get(0);
        int bid = record.get("bid").isNull() ? 0 : record.get("bid").asInt(0);
        entities.add(new RecognizedEntity(bid, label, name, name));
      }
    }
    return entities;
  }

  /**
   * HanLP 分词；词典/模型缺失时降级为空词项集合，后续仍可走子串匹配，
   * 不让分词组件的初始化错误阻断整条问答链路。
   */
  private Set<String> segmentTerms(String question) {
    Set<String> terms = new HashSet<>();
    try {
      List<Term> termList = HanLP.segment(question);
      for (Term term : termList) {
        String word = term.toString();
        int slash = word.indexOf('/');
        if (slash > 0) {
          word = word.substring(0, slash);
        }
        if (!word.isBlank()) {
          terms.add(word);
        }
      }
    } catch (Throwable ignored) {
      // HanLP 不可用时退化为纯子串匹配
    }
    return terms;
  }
}
