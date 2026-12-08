package com.example.springboot.service;

import com.example.springboot.dao.EntityManageMapper;
import com.example.springboot.dao.RelationManageMapper;
import java.util.regex.Pattern;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.neo4j.driver.Value;
import org.neo4j.driver.Values;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Neo4j 图数据库访问。
 *
 * <p>重要：Neo4j 5.x 已弃用内部函数 {@code id(n)}（该 id 从 0 开始、删除后可复用、不稳定）。
 * 本类统一改用节点属性 {@code bid}（业务自增 id）作为 MySQL {@code entity} 表的主键，
 * 通过一个 {@code (:__Counter {name:'entity'})} 节点原子自增，保证与 MySQL 主键一致且不冲突。
 *
 * <p><b>注入防护</b>：Cypher 的标签/关系类型不能参数化，因此所有标签先经过严格白名单校验
 * （仅允许汉字、字母、数字、下划线，且以非数字开头，长度 ≤ 64）；所有业务值（name、bid、id）
 * 一律通过 {@code $param} 传入，语句正文里不再拼接任何用户输入。
 * 这样即使管理端被弱口令攻破，也无法通过 {@code name = "x'}) DETACH DELETE n //"}
 * 之类的输入改写语句结构。
 *
 * <p>连接由 {@link com.example.springboot.config.Neo4jConfig} 统一创建和关闭；
 * 本类不再硬编码地址/账号/密码。
 */
@Service
public class Neo4jService {

  private static final Logger log = LoggerFactory.getLogger(Neo4jService.class);

  /** 标签/关系类型白名单：汉字、字母、数字、下划线，且不能以数字开头。 */
  private static final Pattern SAFE_LABEL = Pattern.compile(
      "[\\p{IsHan}A-Za-z_][\\p{IsHan}A-Za-z0-9_]{0,63}");

  /** 业务名称最大长度。 */
  private static final int MAX_NAME_LENGTH = 200;

  private final Driver driver;

  /** 约束只初始化一次；延迟到首次写入，避免 Neo4j 暂不可用时拖慢应用启动。 */
  private volatile boolean schemaEnsured;

  @Autowired
  private EntityManageMapper entityManageMapper;

  @Autowired
  private RelationManageMapper relationManageMapper;

  public Neo4jService(Driver driver) {
    this.driver = driver;
  }

  /**
   * 初始化必要约束（幂等）。
   *
   * <p>{@code :__Counter(name)} 唯一约束保证 {@link #nextBid()} 的 MERGE 在并发下
   * 也只会产生一个计数器节点，避免出现两个计数器、生成重复 bid。
   *
   * <p>延迟到首次写入时执行：Neo4j 暂不可用不会拖慢应用启动。
   */
  public void ensureSchema() {
    if (schemaEnsured) {
      return;
    }
    synchronized (this) {
      if (schemaEnsured) {
        return;
      }
      try (Session session = driver.session()) {
        session.run("CREATE CONSTRAINT __counter_name_unique IF NOT EXISTS "
            + "FOR (c:__Counter) REQUIRE c.name IS UNIQUE").consume();
      } catch (RuntimeException e) {
        // 约束创建失败不应阻止应用启动（例如只读账号）；记录告警即可。
        log.warn("[Neo4j] 创建 __Counter 唯一约束失败（不影响读取）：{}",
            e.getClass().getSimpleName());
      }
      schemaEnsured = true;
    }
  }

  /** 取得下一个业务 id（原子自增，从 1 开始）。 */
  private int nextBid() {
    ensureSchema();
    try (Session session = driver.session()) {
      Result result = session.run(
          "MERGE (c:__Counter {name:'entity'}) "
              + "ON CREATE SET c.value = 1 "
              + "ON MATCH SET c.value = c.value + 1 "
              + "RETURN c.value AS value");
      return result.next().get("value").asInt();
    }
  }

  // 添加一个实体，返回该实体业务 id（bid）
  public int addEntity(String label, String name) {
    String safeLabel = requireLabel(label);
    String safeName = requireName(name);
    int bid = nextBid();
    try (Session session = driver.session()) {
      session.run("CREATE (n:`" + safeLabel + "` {name: $name, bid: $bid})",
          Values.parameters("name", safeName, "bid", bid)).consume();
    }
    return bid;
  }

  // 根据标签和名字查找实体，返回实体业务 id，若不存在返回 -1
  public int matchEntity(String label, String name) {
    String safeLabel = requireLabel(label);
    String safeName = requireName(name);
    try (Session session = driver.session()) {
      Result result = session.run(
          "MATCH (n:`" + safeLabel + "`) WHERE n.name = $name RETURN n.bid AS bid",
          Values.parameters("name", safeName));
      if (result.hasNext()) {
        Value bid = result.next().get("bid");
        return bid == null || bid.isNull() ? -1 : bid.asInt();
      }
      return -1;
    }
  }

  // 提供一个实体业务 id，统计入度
  public int countInDegree(int id) {
    try (Session session = driver.session()) {
      Result result = session.run(
          "MATCH ()-->(n) WHERE n.bid = $id RETURN count(*) AS c",
          Values.parameters("id", id));
      return result.next().get("c").asInt();
    }
  }

  // 提供一个实体业务 id，统计出度
  public int countOutDegree(int id) {
    try (Session session = driver.session()) {
      Result result = session.run(
          "MATCH (n)-->() WHERE n.bid = $id RETURN count(*) AS c",
          Values.parameters("id", id));
      return result.next().get("c").asInt();
    }
  }

  // 提供一个实体业务 id，返回该实体上有多少条关系
  public int countRelation(int id) {
    return countInDegree(id) + countOutDegree(id);
  }

  // 提供一个实体业务 id，删除该实体
  public void deleteEntity(int id) {
    try (Session session = driver.session()) {
      session.run("MATCH (n) WHERE n.bid = $id DETACH DELETE n",
          Values.parameters("id", id)).consume();
    }
  }

  // 提供一个实体业务 id、新标签和新名字，修改其标签和名字
  public void updateEntity(int id, String oldLabel, String newLabel, String newName) {
    String safeOldLabel = requireLabel(oldLabel);
    String safeNewLabel = requireLabel(newLabel);
    String safeName = requireName(newName);
    try (Session session = driver.session()) {
      session.run("MATCH (n) WHERE n.bid = $id REMOVE n:`" + safeOldLabel
              + "` SET n:`" + safeNewLabel + "`, n.name = $name",
          Values.parameters("id", id, "name", safeName)).consume();
    }
  }

  // 提供起始/结束实体业务 id、关系标签和关系名，添加关系
  public void addRelation(int startId, int endId, String label, String name) {
    String safeLabel = requireLabel(label);
    String safeName = requireName(name);
    try (Session session = driver.session()) {
      session.run("MATCH (n),(b) WHERE n.bid = $startId AND b.bid = $endId "
              + "CREATE (n)-[r:`" + safeLabel + "` {name: $name}]->(b)",
          Values.parameters("startId", startId, "endId", endId, "name", safeName)).consume();
    }
  }

  // 查找关系，若存在返回 1（存在标记），不存在返回 -1
  public int matchRelation(int startId, int endId, String label, String name) {
    String safeLabel = requireLabel(label);
    String safeName = requireName(name);
    try (Session session = driver.session()) {
      Result result = session.run(
          "MATCH (n)-[r:`" + safeLabel + "`]->(b) WHERE n.bid = $startId AND b.bid = $endId "
              + "AND r.name = $name RETURN count(r) AS c",
          Values.parameters("startId", startId, "endId", endId, "name", safeName));
      if (result.hasNext() && result.next().get("c").asInt() > 0) {
        return 1;
      }
      return -1;
    }
  }

  // 删除关系
  public void deleteRelation(int startId, int endId, String label, String name) {
    String safeLabel = requireLabel(label);
    String safeName = requireName(name);
    try (Session session = driver.session()) {
      session.run("MATCH (n)-[r:`" + safeLabel + "`]->(b) WHERE n.bid = $startId "
              + "AND b.bid = $endId AND r.name = $name DELETE r",
          Values.parameters("startId", startId, "endId", endId, "name", safeName)).consume();
    }
  }

  // 修改关系标签和名字
  public void updateRelation(int startId, int endId, String label, String name) {
    String safeLabel = requireLabel(label);
    String safeName = requireName(name);
    try (Session session = driver.session()) {
      session.run("MATCH (n)-[r]->(b) WHERE n.bid = $startId AND b.bid = $endId "
              + "SET r:`" + safeLabel + "`, r.name = $name",
          Values.parameters("startId", startId, "endId", endId, "name", safeName)).consume();
    }
  }

  // 删除该实体上的全部关系
  public void deleteAllRelation(int id) {
    try (Session session = driver.session()) {
      session.run("MATCH (n)-[r]->(b) WHERE n.bid = $id DELETE r",
          Values.parameters("id", id)).consume();
      session.run("MATCH (b)-[r]->(n) WHERE n.bid = $id DELETE r",
          Values.parameters("id", id)).consume();
    }
  }

  // 遍历所有实体，同步到 MySQL entity 表
  public void allEntity() {
    try (Session session = driver.session()) {
      Result result = session.run(
          "MATCH (n) WHERE n.bid IS NOT NULL "
              + "RETURN n.bid AS bid, labels(n) AS labels, n.name AS name");
      while (result.hasNext()) {
        Record record = result.next();
        int id = record.get("bid").asInt();
        String label = firstLabel(record.get("labels"));
        String name = text(record.get("name"));
        if (label == null || name == null) {
          continue;
        }
        entityManageMapper.addEntity(id, label, name);
      }
    }
  }

  // 遍历所有关系，同步到 MySQL entity_relation 表
  public void allRelation() {
    try (Session session = driver.session()) {
      Result result = session.run(
          "MATCH (n)-[r]->(n1) RETURN n.bid AS s, n1.bid AS e, type(r) AS t, r.name AS name");
      while (result.hasNext()) {
        Record record = result.next();
        Value start = record.get("s");
        Value end = record.get("e");
        if (start == null || start.isNull() || end == null || end.isNull()) {
          continue;
        }
        relationManageMapper.addRelation(start.asInt(), end.asInt(),
            record.get("t").asString(), text(record.get("name")));
      }
    }
  }

  private static String firstLabel(Value labels) {
    if (labels == null || labels.isNull() || labels.asList().isEmpty()) {
      return null;
    }
    Object first = labels.asList().get(0);
    return first == null ? null : first.toString();
  }

  private static String text(Value value) {
    return value == null || value.isNull() ? null : value.asString();
  }

  /**
   * 标签/关系类型白名单校验。
   *
   * <p>Cypher 不支持把标签作为参数，只能拼进语句，因此这里是注入防护的关键一环：
   * 含反引号、空格、括号、注释符等任何特殊字符的标签一律拒绝。
   */
  static String requireLabel(String label) {
    String trimmed = label == null ? "" : label.trim();
    if (!SAFE_LABEL.matcher(trimmed).matches()) {
      throw new IllegalArgumentException("非法的图谱标签：只允许汉字、字母、数字与下划线，长度 1-64");
    }
    return trimmed;
  }

  /** 业务名称校验：非空、长度受限、不含控制字符（值本身走参数，不需要转义）。 */
  static String requireName(String name) {
    String trimmed = name == null ? "" : name.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalArgumentException("名称不能为空");
    }
    if (trimmed.length() > MAX_NAME_LENGTH) {
      throw new IllegalArgumentException("名称长度不能超过 " + MAX_NAME_LENGTH + " 个字符");
    }
    for (int i = 0; i < trimmed.length(); i++) {
      if (Character.isISOControl(trimmed.charAt(i))) {
        throw new IllegalArgumentException("名称不能包含控制字符");
      }
    }
    return trimmed;
  }
}
