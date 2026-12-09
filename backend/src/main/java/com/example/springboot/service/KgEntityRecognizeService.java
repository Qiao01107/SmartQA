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
 * M3 知识图谱问答——问句实体识别（识别可视化）。
 *
 * <p><b>定位</b>：本类只服务 {@code POST /kg_recognize}，回答的是「这句话里提到了图谱中的
 * 哪些实体」，用于联调与演示时查看识别结果。<b>生产问答链路不经过本类</b>。
 *
 * <p><b>与主链路的分工和语义差异（重要）</b>：
 * 主链路的实体匹配在 {@link GraphEvidenceService} 的实体解析步骤，语义是「候选短语与节点
 * {@code name} 完全相等」，同名多节点按「度数降序、bid 升序」确定性消歧。之所以必须严格：
 * 匹配结果直接决定 Cypher 的查询起点，放宽一步就会把「张三丰」当成「张三」去查，
 * 把另一个人的属性当作答案返回。
 *
 * <p>本类反过来采用「分词词项相等 <b>或</b> 问句子串包含」，覆盖面更宽，适合展示「提到了什么」，
 * 但这种宽匹配不能作为查询依据。因此同一个问句在两处可能给出不同结果
 * （例如「张三丰的职称」：本类命中「张三」，主链路不命中）——这是有意的宽窄分工，不是缺陷；
 * 演示时若要两处对照，需说明这一点。
 *
 * <p>识别只负责「问句里涉及哪个图谱实体」；关系查询、证据整理、来源拼接都在
 * {@link GraphEvidenceService}。未命中实体时返回空列表，不允许编造实体。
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
   * 从 Neo4j 读取全部带名称的节点，作为实体候选集。
   *
   * <p><b>已知限制</b>：整表读取，没有 LIMIT、也没有缓存——每次调用都会把全库节点名拉一遍。
   * 当前种子图谱只有 6 个节点，代价可以忽略；图谱规模上去之后这里会先成为瓶颈，
   * 届时应当改成「按候选短语查询」（主链路的实体解析走的就是这条路）或加短周期缓存。
   * 暂时不改的理由：本类只服务调试接口，不在用户请求的关键路径上。
   */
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
