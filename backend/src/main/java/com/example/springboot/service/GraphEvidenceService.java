package com.example.springboot.service;

import static org.neo4j.driver.Values.parameters;

import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.GraphTriple;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.neo4j.driver.Value;
import org.springframework.stereotype.Service;

/**
 * 图谱证据检索（M3：实体识别 + 同名消歧 + 有界参数化查询 + 真实三元组）。
 *
 * <p>为什么不让新链路直接复用 {@link Neo4jService}：它面向管理端 CRUD，除 {@code nextBid()}
 * 外全部 Cypher 为字符串拼接，不能承接用户问题里的任意词；而且它只返回 id 或计数，
 * 拿不到「实体-关系-实体」原文，无法构造可核验的 {@link Evidence}。
 *
 * <p><b>匹配语义（与既有传统问答保持一致，不放宽也不收紧）</b>：
 * <ol>
 *   <li>实体：节点 {@code name} 与候选短语<b>完全相等</b>，不做模糊匹配；</li>
 *   <li>关系：{@code type(r)} 必须出现在<b>问题分词</b>里（经领域同义词归一，例如 属于→所属）。
 *       这一条是防误召回的关键：问题里没提到的关系，即使实体存在也不返回
 *       （否则「张三的邮箱是什么」会被张三的职称关系污染）；</li>
 *   <li>方向：问题含「谁/哪位/哪些人/什么人」时查入向关系（谁属于计算机学院），
 *       否则查出向关系（张三的职称）。方向只影响查询起点，不改变三元组的主语/宾语。</li>
 * </ol>
 *
 * <p><b>硬边界</b>：
 * <ul>
 *   <li>只读：本类没有任何写 Cypher，也不开放任意 Cypher 执行入口；</li>
 *   <li>参数化：所有用户词都通过 {@code $param} 传入，语句正文里不出现问题内容；</li>
 *   <li>有界：深度固定 1 跳（不使用变长路径），实体 ≤ {@value #MAX_ENTITIES}，
 *       关系总数 ≤ {@value #MAX_RELATIONS}，单次查询 ≤ {@value #MAX_ROWS_PER_QUERY} 行；</li>
 *   <li>真实：{@code sourceId} 只由节点 {@code bid} 与关系 {@code elementId} 拼接，
 *       缺失时标 {@code unknown}，绝不补一个像 ID 的假值；无命中返回空列表。</li>
 * </ul>
 */
@Service
public class GraphEvidenceService {

  /** 证据来源类型。 */
  public static final String SOURCE_TYPE = "GRAPH";

  /** 检索方式标识，写入 Evidence 供审计核对。 */
  public static final String RETRIEVAL_METHOD = "NEO4J_ENTITY_RELATION";

  /** 检索方式标识：实体自身属性（与关系证据区分，便于上层按「方面」取舍）。 */
  public static final String RETRIEVAL_METHOD_PROPERTY = "NEO4J_ENTITY_PROPERTY";

  /** 三元组方向：实体是主语。 */
  public static final String DIRECTION_OUTGOING = "OUTGOING";

  /** 三元组方向：实体是宾语。 */
  public static final String DIRECTION_INCOMING = "INCOMING";

  /** 查询深度上限：固定 1 跳，不支持可变长度路径。 */
  public static final int MAX_HOPS = 1;

  /** 最多解析多少个实体。 */
  private static final int MAX_ENTITIES = 4;

  /** 单轮最多返回多少条关系证据。 */
  private static final int MAX_RELATIONS = 20;

  /** 单次 Cypher 最多返回多少行。 */
  private static final int MAX_ROWS_PER_QUERY = 10;

  /** 单个实体名最多保留多少个同名候选（用于消歧统计）。 */
  private static final int MAX_NAME_CANDIDATES = 5;

  /**
   * 关系句式模板（按关系类型覆盖默认句式）。
   *
   * <p>默认句式 {@code 主语+的+关系+是+宾语} 只适合<b>名词性关系</b>（职称、所属），
   * 动词性关系套用会得到「计算机学院的开设是软件工程」这种不通顺的表述，
   * 因此对真实存在的动词性关系单独给出句式。
   *
   * <p><b>硬约束</b>：每条都必须对应图谱里<b>真实存在</b>的关系类型。
   * 不预置库里没有的关系——那等于凭空虚构图谱结构。新增关系类型时，
   * 若其语义是动词，在这里补一行即可；未登记的类型自动回落默认句式。
   *
   * <p>占位符一律用显式索引（{@code %1$s} 主语 / {@code %2$s} 关系 / {@code %3$s} 宾语），
   * 不能用裸 {@code %s}：动词句式只需要主语和宾语，裸占位符会按顺序吃掉「关系」，
   * 生成「计算机学院开设开设」这种错句。
   */
  private static final Map<String, String> RELATION_SENTENCE_TEMPLATES = Map.of(
      // 真实关系：计算机学院-[开设]->软件工程
      "开设", "%1$s开设%3$s");

  /** 默认句式：名词性关系（张三的职称是教授 / 张三的所属是计算机学院）。 */
  private static final String DEFAULT_SENTENCE_TEMPLATE = "%1$s的%2$s是%3$s";

  /** 响应内证据标识前缀，与统一检索链路保持一致。 */
  private static final String EVIDENCE_ID_PREFIX = "EV-";

  /**
   * 实体候选查询：一次取回全部候选短语对应的节点，避免「一个短语一次往返」。
   *
   * <p>同名节点按「关系数降序、bid 升序」排序，第一行即消歧结果。
   * 用 {@code OPTIONAL MATCH ... count(r)} 一次拿到候选数量与度数，避免 N+1 查询。
   * 只取有 {@code bid} 的节点：没有业务标识的节点无法生成可追溯来源。
   */
  private static final String ENTITY_CYPHER =
      "MATCH (n) WHERE n.name IN $names AND n.bid IS NOT NULL "
          + "OPTIONAL MATCH (n)-[r]-() "
          + "RETURN n.name AS name, n.bid AS bid, labels(n) AS labels, count(r) AS degree "
          + "ORDER BY n.name ASC, degree DESC, n.bid ASC "
          + "LIMIT $limit";

  /** 出向关系：实体是主语。 */
  private static final String OUTGOING_CYPHER =
      "MATCH (a)-[r]->(b) "
          + "WHERE a.bid = $bid AND type(r) IN $relations AND b.name IS NOT NULL "
          + "RETURN a.name AS subject, a.bid AS subjectBid, "
          + "type(r) AS relation, b.name AS object, b.bid AS objectBid, "
          + "elementId(r) AS relationId "
          + "LIMIT $limit";

  /** 入向关系：实体是宾语（谁属于计算机学院）。 */
  private static final String INCOMING_CYPHER =
      "MATCH (a)<-[r]-(b) "
          + "WHERE a.bid = $bid AND type(r) IN $relations AND b.name IS NOT NULL "
          + "RETURN b.name AS subject, b.bid AS subjectBid, "
          + "type(r) AS relation, a.name AS object, a.bid AS objectBid, "
          + "elementId(r) AS relationId "
          + "LIMIT $limit";

  /**
   * 实体自身属性：关系之外的第二类结构化事实（例如 软件工程-[概念]->…）。
   *
   * <p>属性名同样来自图谱本身（{@code keys(n)}），代码不预设「概念/特点」这类词：
   * 图谱里登记了哪些属性，问答就能回答哪些方面。
   */
  private static final String PROPERTY_CYPHER =
      "MATCH (n) WHERE n.bid = $bid "
          + "RETURN n.name AS subject, properties(n) AS props";

  /** 不作为「方面」暴露的技术字段（图谱内部标识，不是知识）。 */
  private static final Set<String> TECHNICAL_PROPERTIES = Set.of(
      "name", "bid", "id", "createdAt", "updatedAt", "createTime", "updateTime");

  /** 实体已有的方面（出向关系类型 + 自身属性名）。 */
  private static final String ENTITY_FACETS_CYPHER =
      "MATCH (a) WHERE a.name = $name AND a.bid IS NOT NULL "
          + "OPTIONAL MATCH (a)-[r]->(b) "
          + "WITH a, collect(DISTINCT type(r)) AS rels "
          + "RETURN rels, keys(a) AS props LIMIT 1";

  /** 生成示例问题用的关系事实（排除人员节点：示例只展示知识性问题）。 */
  private static final String EXAMPLE_RELATION_CYPHER =
      "MATCH (a)-[r]->(b) "
          + "WHERE a.bid IS NOT NULL AND a.name IS NOT NULL AND b.name IS NOT NULL "
          + "AND NOT any(l IN labels(a) WHERE toLower(l) = 'person') "
          + "RETURN a.name AS subject, type(r) AS facet LIMIT $limit";

  /** 生成示例问题用的属性事实。 */
  private static final String EXAMPLE_PROPERTY_CYPHER =
      "MATCH (n) WHERE n.bid IS NOT NULL AND n.name IS NOT NULL "
          + "AND NOT any(l IN labels(n) WHERE toLower(l) = 'person') "
          + "RETURN n.name AS subject, keys(n) AS props LIMIT $limit";

  /** 每个实体最多取多少条属性证据。 */
  private static final int MAX_PROPERTIES_PER_ENTITY = 3;

  /** 单个属性值写进证据时的最大长度，避免长文本撑爆答案。 */
  private static final int MAX_PROPERTY_VALUE_LENGTH = 120;

  private final Driver driver;
  private final QueryNormalizer queryNormalizer;

  public GraphEvidenceService(Driver driver, QueryNormalizer queryNormalizer) {
    this.driver = driver;
    this.queryNormalizer = queryNormalizer;
  }

  /**
   * 按归一化分词检索图谱证据。
   *
   * @param terms    归一化后的分词（已去停用词、同义词已归一到知识库用词）
   * @param question 原始问题，仅用于判断关系方向（不拼进 Cypher）
   * @return 证据列表；无命中时为空列表（不是 null）
   * @throws RuntimeException 图谱不可用或查询失败，由调用方决定降级策略
   */
  public List<Evidence> retrieve(List<String> terms, String question) {
    List<String> relationWords = distinct(terms);
    if (relationWords.isEmpty()) {
      // 没有任何词就不可能匹配到关系，直接返回空，不发起无意义查询。
      return List.of();
    }
    List<String> entityPhrases = queryNormalizer.candidatePhrases(relationWords);
    if (entityPhrases.isEmpty()) {
      return List.of();
    }

    boolean incoming = prefersIncoming(question);
    List<Evidence> evidence = new ArrayList<>();
    Set<String> seen = new LinkedHashSet<>();
    try (Session session = driver.session()) {
      List<EntityNode> entities = resolveEntities(session, entityPhrases);
      collect(session, entities, relationWords, incoming, evidence, seen);
      if (evidence.isEmpty()) {
        // 方向判断只认「谁 / 哪位」这类词，像「软件工程是哪个学院开设的」会漏判。
        // 首轮为空时按相反方向再查一次兜底：证据仍是库中真实三元组，
        // 只是方向可能不是提问者本意，不构成编造；两轮都空才返回空。
        collect(session, entities, relationWords, !incoming, evidence, seen);
      }
    }
    return evidence;
  }

  /**
   * 解析问题中的实体名（只返回一个：与检索一致的长词优先、度数消歧）。
   *
   * <p>仅在「没有可用证据」时被调用一次，用于告诉用户知识库收录了该实体的哪些方面。
   */
  public String resolveEntityName(List<String> terms) {
    List<String> words = distinct(terms);
    if (words.isEmpty()) {
      return null;
    }
    List<String> phrases = queryNormalizer.candidatePhrases(words);
    if (phrases.isEmpty()) {
      return null;
    }
    try (Session session = driver.session()) {
      List<EntityNode> entities = resolveEntities(session, phrases);
      return entities.isEmpty() ? null : entities.get(0).name;
    }
  }

  /**
   * 某个实体在图谱中实际拥有的方面（出向关系类型 + 自身属性名）。
   *
   * @param entityName 实体名，可为 null
   * @return 去重后的方面列表；实体不存在或查询失败返回空列表
   */
  public List<String> facetsOf(String entityName) {
    if (entityName == null || entityName.isBlank()) {
      return List.of();
    }
    try (Session session = driver.session()) {
      Result result = session.run(ENTITY_FACETS_CYPHER, parameters("name", entityName));
      if (!result.hasNext()) {
        return List.of();
      }
      Record record = result.next();
      Set<String> facets = new LinkedHashSet<>();
      Value rels = record.get("rels");
      if (rels != null && !rels.isNull()) {
        for (Value item : rels.values()) {
          addFacet(facets, item.isNull() ? null : item.asString());
        }
      }
      Value props = record.get("props");
      if (props != null && !props.isNull()) {
        for (Value item : props.values()) {
          addFacet(facets, item.isNull() ? null : item.asString());
        }
      }
      return new ArrayList<>(facets);
    }
  }

  /** 按指定方向查询各实体的一跳关系与自身属性，结果去重后累加到 evidence。 */
  private void collect(Session session, List<EntityNode> entities, List<String> relationWords,
      boolean incoming, List<Evidence> evidence, Set<String> seen) {
    for (EntityNode entity : entities) {
      if (evidence.size() >= MAX_RELATIONS) {
        return;
      }
      int remaining = MAX_RELATIONS - evidence.size();
      for (Evidence item : queryRelations(session, entity, relationWords, incoming, remaining)) {
        if (seen.add(item.getSourceId())) {
          evidence.add(item);
        }
      }
      // 实体自身属性：关系之外的知识（例如「软件工程的概念」）。
      // 是否采用由检索层按「问题所问方面」决定，这里只如实召回。
      for (Evidence item : queryProperties(session, entity)) {
        if (seen.add(item.getSourceId())) {
          evidence.add(item);
        }
      }
    }
  }

  /**
   * 按图谱实际内容生成示例问题。
   *
   * <p>不写死任何问题：关系事实生成「实体 + 的 + 关系 + 是什么」，属性事实生成
   * 「实体 + 的 + 属性 + 是什么」。因此示例永远与当前图谱一致，
   * 不会出现「示例里问了、系统答不上」的假演示。
   *
   * @param limit 最多返回多少条
   * @return 示例问题；图谱为空或查询失败时返回空列表（调用方需容忍）
   */
  public List<String> examples(int limit) {
    int cap = Math.max(1, Math.min(limit, 10));
    Set<String> examples = new LinkedHashSet<>();
    try (Session session = driver.session()) {
      Result props = session.run(EXAMPLE_PROPERTY_CYPHER, parameters("limit", cap * 3));
      while (props.hasNext() && examples.size() < cap) {
        Record record = props.next();
        String subject = text(record, "subject");
        if (subject == null) {
          continue;
        }
        Value keys = record.get("props");
        if (keys == null || keys.isNull()) {
          continue;
        }
        for (Value item : keys.values()) {
          if (examples.size() >= cap) {
            break;
          }
          String facet = item.isNull() ? null : item.asString();
          if (facet == null || TECHNICAL_PROPERTIES.contains(facet)) {
            continue;
          }
          examples.add(subject + "的" + facet + "是什么");
        }
      }
      if (examples.size() < cap) {
        Result rels = session.run(EXAMPLE_RELATION_CYPHER, parameters("limit", cap * 3));
        while (rels.hasNext() && examples.size() < cap) {
          Record record = rels.next();
          String subject = text(record, "subject");
          String facet = text(record, "facet");
          if (subject != null && facet != null) {
            examples.add(subject + "的" + facet + "是什么");
          }
        }
      }
    }
    return new ArrayList<>(examples);
  }

  private void addFacet(Set<String> target, String facet) {
    if (facet == null) {
      return;
    }
    String trimmed = facet.trim();
    if (trimmed.isEmpty() || TECHNICAL_PROPERTIES.contains(trimmed)) {
      return;
    }
    target.add(trimmed);
  }

  /** 解析实体：候选短语按「长词优先」逐个尝试，同名多节点按度数消歧。 */
  private List<EntityNode> resolveEntities(Session session, List<String> phrases) {
    Map<String, List<EntityNode>> candidatesByName = queryEntities(session, phrases);
    List<EntityNode> entities = new ArrayList<>();
    Set<String> resolvedNames = new LinkedHashSet<>();
    for (String phrase : phrases) {
      if (entities.size() >= MAX_ENTITIES) {
        break;
      }
      if (!resolvedNames.add(phrase)) {
        continue;
      }
      List<EntityNode> candidates = candidatesByName.get(phrase);
      if (candidates == null || candidates.isEmpty()) {
        continue;
      }
      // 消歧：候选已按「度数降序、bid 升序」排序，取第一个即为确定性选择。
      EntityNode chosen = candidates.get(0);
      chosen.ambiguousCandidates = candidates.size();
      entities.add(chosen);
    }
    return entities;
  }

  /** 一次查询全部候选短语对应的节点，按节点名分组，组内保持「度数降序、bid 升序」。 */
  private Map<String, List<EntityNode>> queryEntities(Session session, List<String> phrases) {
    Result result = session.run(ENTITY_CYPHER,
        parameters("names", phrases, "limit", MAX_ENTITIES * MAX_NAME_CANDIDATES));
    Map<String, List<EntityNode>> byName = new LinkedHashMap<>();
    while (result.hasNext()) {
      Record record = result.next();
      String nodeName = text(record, "name");
      Long bid = number(record, "bid");
      if (nodeName == null || bid == null) {
        continue;
      }
      byName.computeIfAbsent(nodeName, key -> new ArrayList<>())
          .add(new EntityNode(nodeName, bid, textList(record, "labels")));
    }
    return byName;
  }

  private List<Evidence> queryRelations(Session session, EntityNode entity,
      List<String> relationWords, boolean incoming, int limit) {
    String cypher = incoming ? INCOMING_CYPHER : OUTGOING_CYPHER;
    // 双保险：既把 LIMIT 传给 Cypher，也在 Java 侧截断——即使驱动返回更多行，
    // 单轮证据数量也不会突破上限。
    int cap = Math.min(MAX_ROWS_PER_QUERY, Math.max(1, limit));
    Result result = session.run(cypher,
        parameters("bid", entity.bid, "relations", relationWords, "limit", cap));
    List<Evidence> list = new ArrayList<>();
    while (result.hasNext()) {
      Record record = result.next();
      String subject = text(record, "subject");
      String object = text(record, "object");
      String relation = text(record, "relation");
      if (subject == null || object == null || relation == null) {
        continue;
      }
      Long subjectBid = number(record, "subjectBid");
      Long objectBid = number(record, "objectBid");
      String relationId = text(record, "relationId");

      GraphTriple triple = new GraphTriple(subject, subjectBid, relation, relationId, object,
          objectBid, incoming ? DIRECTION_INCOMING : DIRECTION_OUTGOING,
          entity.ambiguousCandidates);

      Evidence item = new Evidence();
      item.setSourceType(SOURCE_TYPE);
      item.setSourceId(buildSourceId(subjectBid, relationId, objectBid));
      // 内容只用真实三元组原文组织，不添加任何推断。
      item.setContent(buildContent(subject, relation, object));
      // 图谱没有「召回分数」这一概念；宁可留空，也不把相似度包装成正确率。
      item.setScore(null);
      item.setRetrievalMethod(RETRIEVAL_METHOD);
      item.setSourceVersion(null);
      item.setSourceSnapshot("(" + subject + ")-[" + relation + "]->(" + object + ")");
      item.setTriple(triple);
      item.setEvidenceId(buildEvidenceId(item));
      list.add(item);
      if (list.size() >= cap) {
        break;
      }
    }
    return list;
  }

  /**
   * 用真实三元组组织证据文案。
   *
   * <p>只做句式选择，不添加任何推断：主语、关系、宾语都是库里的原值。
   * 模板用显式索引占位符，因此三个参数始终按「主语、关系、宾语」顺序传入，
   * 句式用不到「关系」时也不会错位。
   */
  private String buildContent(String subject, String relation, String object) {
    String template = RELATION_SENTENCE_TEMPLATES.getOrDefault(relation,
        DEFAULT_SENTENCE_TEMPLATE);
    return String.format(template, subject, relation, object);
  }

  /**
   * 实体自身属性证据（最多 {@value #MAX_PROPERTIES_PER_ENTITY} 条）。
   *
   * <p>内容只用「实体 + 的 + 属性名 + 是 + 真实属性值」，不补任何推断；
   * 技术字段（name/bid 等）不参与，避免把图谱内部标识当成知识。
   */
  private List<Evidence> queryProperties(Session session, EntityNode entity) {
    Result result = session.run(PROPERTY_CYPHER, parameters("bid", entity.bid));
    List<Evidence> list = new ArrayList<>();
    if (!result.hasNext()) {
      return list;
    }
    Record record = result.next();
    String subject = text(record, "subject");
    Value props = record.get("props");
    if (subject == null || props == null || props.isNull()) {
      return list;
    }
    for (String key : props.keys()) {
      if (list.size() >= MAX_PROPERTIES_PER_ENTITY) {
        break;
      }
      if (TECHNICAL_PROPERTIES.contains(key)) {
        continue;
      }
      Value value = props.get(key);
      if (value == null || value.isNull()) {
        continue;
      }
      String text = propertyText(value);
      if (text == null || text.isBlank()) {
        continue;
      }
      Evidence item = new Evidence();
      item.setSourceType(SOURCE_TYPE);
      item.setSourceId("bid:" + entity.bid + "|prop:" + key + "|bid:" + entity.bid);
      item.setContent(subject + "的" + key + "是" + text);
      item.setScore(null);
      item.setRetrievalMethod(RETRIEVAL_METHOD_PROPERTY);
      item.setSourceVersion(null);
      item.setSourceSnapshot("(" + subject + ")-[" + key + "]->(" + shorten(text) + ")");
      list.add(item);
    }
    return list;
  }

  /** 只接受标量属性值；容器/节点类型不是「知识」，直接跳过。 */
  private String propertyText(Value value) {
    if (value.type().name().startsWith("LIST") || value.type().name().startsWith("MAP")
        || value.type().name().startsWith("NODE") || value.type().name().startsWith("RELATIONSHIP")
        || value.type().name().startsWith("PATH")) {
      return null;
    }
    String text = value.asString();
    return text == null ? null : text.trim();
  }

  private String shorten(String text) {
    return text.length() <= MAX_PROPERTY_VALUE_LENGTH
        ? text
        : text.substring(0, MAX_PROPERTY_VALUE_LENGTH);
  }

  /**
   * 判断关系方向：问题在问「谁 …」时，实体更可能是宾语。
   *
   * <p>只认明确的疑问代词，不靠「哪些」判断——「计算机学院有哪些专业」虽然含「哪些」，
   * 但问的是学院的下属对象，不能据此把入向关系（张三属于计算机学院）当答案。
   */
  private boolean prefersIncoming(String question) {
    if (question == null) {
      return false;
    }
    String normalized = queryNormalizer.normalize(question);
    return normalized.contains("谁") || normalized.contains("哪位")
        || normalized.contains("哪些人") || normalized.contains("什么人");
  }

  /**
   * 构造图谱来源标识：只用真实标识拼接。
   *
   * <p>{@code elementId(r)} 是 Neo4j 图内唯一标识，不是业务主键，也不能跨备份保持不变，
   * 因此只作为「本次定位到的关系实例」记录，不冒充 MySQL 记录 ID。
   */
  private String buildSourceId(Long subjectBid, String relationId, Long objectBid) {
    return (subjectBid != null ? "bid:" + subjectBid : "node:unknown")
        + '|'
        + (relationId != null ? "rel:" + relationId : "rel:unknown")
        + '|'
        + (objectBid != null ? "bid:" + objectBid : "node:unknown");
  }

  /**
   * 生成响应内证据标识。
   *
   * <p>派生规则与统一检索链路（{@code RetrievalService}）完全一致，种子同为
   * {@code 来源类型|来源标识|证据原文}，取 SHA-256 前 8 字节的十六进制。
   * 之所以在这里就要算出来：主链路的补值逻辑是「为空才补」，一旦本类产出的证据
   * 不带 ID，两条路径对同一枚三元组就会给出不同标识，前端按 evidenceId 跟踪证据时
   * 会出现对不上的情况（调试接口尤其明显）。
   *
   * <p>{@code evidenceId} 只是<b>单次响应内</b>的稳定标识，用于前端去重与定位，
   * 不是业务主键，也不承担跨轮次的稳定性承诺。
   */
  private String buildEvidenceId(Evidence evidence) {
    String seed = evidence.getSourceType() + "|" + evidence.getSourceId() + "|"
        + evidence.getContent();
    return EVIDENCE_ID_PREFIX + shortHash(seed);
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

  private List<String> distinct(List<String> terms) {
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
        if (set.size() >= QueryNormalizer.MAX_TERMS) {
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

  private List<String> textList(Record record, String key) {
    Value value = record.get(key);
    if (value == null || value.isNull()) {
      return List.of();
    }
    return value.asList(item -> item.isNull() ? "" : item.asString());
  }

  /** 已解析的实体节点。 */
  private static final class EntityNode {

    private final String name;
    private final Long bid;
    private final List<String> labels;
    private int ambiguousCandidates = 1;

    private EntityNode(String name, Long bid, List<String> labels) {
      this.name = name;
      this.bid = bid;
      this.labels = labels == null ? List.of() : labels;
    }
  }
}
