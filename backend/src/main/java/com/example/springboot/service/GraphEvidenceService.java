package com.example.springboot.service;

import static org.neo4j.driver.Values.parameters;

import com.example.springboot.dto.Evidence;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.neo4j.driver.Value;
import org.springframework.stereotype.Service;

/**
 * 图谱证据检索（只读、参数化、有界）。
 *
 * <p>为什么不让新链路直接复用 {@link Neo4jService}：
 * <ul>
 *   <li>{@code Neo4jService} 面向管理端 CRUD，除 {@code nextBid()} 外全部 Cypher 为字符串拼接，
 *       不能承接用户问题里的任意词；</li>
 *   <li>它只返回 id 或计数，拿不到「实体-关系-实体」的原文，无法构造可核验的 {@link Evidence}。</li>
 * </ul>
 * 因此这里从零实现查询，<b>全部使用 {@code $param} 占位</b>，并复用
 * {@code Neo4jConfig} 提供的同一个 Driver Bean，不新建连接池。
 *
 * <p>匹配语义刻意与既有传统问答保持一致（起点按 {@code n.name} 精确匹配、关系按 {@code type(r)} 精确匹配），
 * 不擅自放宽或收紧，以免新旧链路对同一问题给出不同结论。
 *
 * <p>本阶段范围：一跳关系、固定条数上限。多跳路径、实体消歧与调试接口属于后续阶段，
 * 这里不做，也不假装已经支持。
 */
@Service
public class GraphEvidenceService {

  /** 证据来源类型。 */
  public static final String SOURCE_TYPE = "GRAPH";

  /** 检索方式标识，写入 Evidence 供审计核对。 */
  public static final String RETRIEVAL_METHOD = "NEO4J_ONE_HOP";

  /** 参与匹配的最大词数，避免长问题把 (n*(n-1)/2) 组查询放大到不可控。 */
  private static final int MAX_TERMS = 8;

  /** 单个「实体+关系词」组合最多取多少条关系。 */
  private static final int MAX_ROWS_PER_PAIR = 5;

  /**
   * 一跳关系查询：返回真实节点与关系的标识，用于构造可核验证据。
   *
   * <p>{@code elementId(r)} 是 Neo4j 5 的图内唯一标识；它<b>不是</b>业务主键，
   * 也不能跨备份恢复保持不变，因此只作为「本次查询定位到的具体关系实例」写入证据，
   * 不会冒充 MySQL 记录 ID。
   */
  private static final String ONE_HOP_CYPHER =
      "MATCH (a)-[r]->(b) "
          + "WHERE a.name = $subject AND type(r) = $relation "
          + "RETURN a.name AS subjectName, a.bid AS subjectBid, "
          + "type(r) AS relationType, r.name AS relationName, "
          + "b.name AS objectName, b.bid AS objectBid, "
          + "elementId(r) AS relationElementId "
          + "LIMIT $limit";

  private final Driver driver;

  public GraphEvidenceService(Driver driver) {
    this.driver = driver;
  }

  /**
   * 按分词结果检索一跳关系证据。
   *
   * @param terms 分词结果
   * @return 证据列表；无命中时为空列表（不是 null）
   * @throws RuntimeException 图谱不可用或查询失败，由调用方决定降级策略
   */
  public List<Evidence> retrieve(String[] terms) {
    List<String> termList = distinctTerms(terms);
    if (termList.size() < 2) {
      // 单个词构不成「实体-关系-实体」，直接返回空，不发起无意义查询。
      return List.of();
    }
    List<Evidence> evidence = new ArrayList<>();
    try (Session session = driver.session()) {
      for (int i = 0; i < termList.size(); i++) {
        for (int j = i + 1; j < termList.size(); j++) {
          evidence.addAll(queryOneHop(session, termList.get(i), termList.get(j)));
        }
      }
    }
    return evidence;
  }

  private List<Evidence> queryOneHop(Session session, String subject, String relation) {
    Result result = session.run(ONE_HOP_CYPHER,
        parameters("subject", subject, "relation", relation, "limit", MAX_ROWS_PER_PAIR));
    List<Evidence> list = new ArrayList<>();
    while (result.hasNext()) {
      Record record = result.next();
      String subjectName = text(record, "subjectName");
      String objectName = text(record, "objectName");
      if (subjectName == null || objectName == null) {
        continue;
      }
      Long subjectBid = number(record, "subjectBid");
      Long objectBid = number(record, "objectBid");
      String relationType = text(record, "relationType");
      String relationName = text(record, "relationName");
      String relationElementId = text(record, "relationElementId");
      String relationLabel = relationType != null ? relationType
          : (relationName != null ? relationName : relation);

      Evidence item = new Evidence();
      item.setSourceType(SOURCE_TYPE);
      item.setSourceId(buildSourceId(subjectBid, relationElementId, objectBid));
      item.setContent(subjectName + "的" + relationLabel + "是" + objectName);
      // 图谱没有「召回分数」这一概念；宁可留空，也不把相似度包装成正确率。
      item.setScore(null);
      item.setRetrievalMethod(RETRIEVAL_METHOD);
      item.setSourceVersion(null);
      item.setSourceSnapshot("(" + subjectName + ")-[" + relationLabel + "]->(" + objectName + ")");
      list.add(item);
    }
    return list;
  }

  /**
   * 构造图谱来源标识。
   *
   * <p>只用真实标识拼接：节点 {@code bid} 来自图谱属性、关系 {@code elementId} 来自 Neo4j 本身。
   * 任一缺失时如实标注「无业务 ID」，绝不补一个像 ID 的假值。
   */
  private String buildSourceId(Long subjectBid, String relationElementId, Long objectBid) {
    StringBuilder builder = new StringBuilder();
    builder.append(subjectBid != null ? "bid:" + subjectBid : "node:unknown");
    builder.append('|');
    builder.append(relationElementId != null ? "rel:" + relationElementId : "rel:unknown");
    builder.append('|');
    builder.append(objectBid != null ? "bid:" + objectBid : "node:unknown");
    return builder.toString();
  }

  private List<String> distinctTerms(String[] terms) {
    Set<String> set = new LinkedHashSet<>();
    if (terms != null) {
      for (String term : terms) {
        if (term == null) {
          continue;
        }
        String trimmed = term.trim();
        if (!trimmed.isEmpty()) {
          set.add(trimmed);
        }
        if (set.size() >= MAX_TERMS) {
          break;
        }
      }
    }
    return new ArrayList<>(set);
  }

  private String text(Record record, String key) {
    Value value = record.get(key);
    if (value == null || value.isNull()) {
      return null;
    }
    String text = value.asString();
    return text == null || text.trim().isEmpty() ? null : text.trim();
  }

  private Long number(Record record, String key) {
    Value value = record.get(key);
    if (value == null || value.isNull()) {
      return null;
    }
    return value.asLong();
  }
}
