package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.neo4j.driver.Values.parameters;

import com.example.springboot.dto.Evidence;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;

/**
 * 图谱证据「与库同步」测试（M3 交付标准：修改或删除测试关系后，展示结果同步变化）。
 *
 * <p><b>为什么单独一个类</b>：{@link GraphEvidenceRealNeo4jTest} 的契约是「只读、不碰真实图」，
 * 本类必须写库才能验证同步性。两类职责不同，混在一起会让「只读测试」这个保证失效。
 *
 * <p><b>写库的安全边界</b>：
 * <ul>
 *   <li>只操作两个固定临时 bid（{@value #TEMP_SUBJECT_BID} / {@value #TEMP_OBJECT_BID}），
 *       与种子数据（bid 1~6）不重叠，误删也伤不到真实节点；</li>
 *   <li>临时节点名带 {@code M3} 前缀，与真实实体名不可能重名，不会被消歧逻辑取错；</li>
 *   <li>每个用例 {@code @BeforeEach} 先清、{@code @AfterEach} 再清，断言失败也不会留下脏数据；</li>
 *   <li>{@code @AfterAll} 兜底再清一次，防止 JVM 提前退出漏掉 {@code @AfterEach}。</li>
 * </ul>
 *
 * <p><b>凭据</b>：与只读测试一致，只从 {@code NEO4J_URI / NEO4J_USER / NEO4J_PASSWORD}
 * 读取，未配置时整类跳过，不伪造「已通过真实图谱测试」的结论。
 */
@EnabledIfEnvironmentVariable(named = "NEO4J_PASSWORD", matches = ".+")
class GraphEvidenceMutationSyncTest {

  /** 临时主语 bid，落在种子数据（1~6）之外的高位区间。 */
  private static final long TEMP_SUBJECT_BID = 990_000_001L;

  /** 临时宾语 bid。 */
  private static final long TEMP_OBJECT_BID = 990_000_002L;

  /** 临时主语名：带 M3 前缀，长度 ≤ 12，保证能被 candidatePhrases 原样保留。 */
  private static final String TEMP_SUBJECT = "M3临时甲";

  /** 临时宾语名。 */
  private static final String TEMP_OBJECT = "M3临时乙";

  /** 初始关系类型。 */
  private static final String RELATION = "M3同步关系";

  /** 改类型后的关系类型。 */
  private static final String RENAMED_RELATION = "M3同步新关系";

  private static Driver driver;
  private static GraphEvidenceService service;

  @BeforeAll
  static void setUp() {
    String uri = System.getenv().getOrDefault("NEO4J_URI", "bolt://127.0.0.1:7687");
    String user = System.getenv().getOrDefault("NEO4J_USER", "neo4j");
    driver = GraphDatabase.driver(uri, AuthTokens.basic(user, System.getenv("NEO4J_PASSWORD")),
        Config.builder().withConnectionTimeout(5, TimeUnit.SECONDS).build());
    service = new GraphEvidenceService(driver, new QueryNormalizer());
  }

  @AfterAll
  static void tearDown() {
    if (driver == null) {
      return;
    }
    try {
      cleanTempNodes();
    } finally {
      driver.close();
    }
  }

  @BeforeEach
  void cleanBefore() {
    cleanTempNodes();
  }

  @AfterEach
  void cleanAfter() {
    cleanTempNodes();
  }

  @Test
  @DisplayName("S1 新增关系后证据出现：建关系前为空，建关系后能检回真实三元组")
  void evidenceAppearsAfterRelationCreated() {
    assertThat(retrieveBySubject()).as("建关系前不应有证据").isEmpty();

    createPair(TEMP_SUBJECT, TEMP_SUBJECT_BID, RELATION, TEMP_OBJECT, TEMP_OBJECT_BID);

    List<Evidence> evidence = retrieveBySubject();
    assertThat(evidence).hasSize(1);
    Evidence item = evidence.get(0);
    assertThat(item.getContent()).isEqualTo(TEMP_SUBJECT + "的" + RELATION + "是" + TEMP_OBJECT);
    assertThat(item.getTriple().getSubject()).isEqualTo(TEMP_SUBJECT);
    assertThat(item.getTriple().getRelation()).isEqualTo(RELATION);
    assertThat(item.getTriple().getObject()).isEqualTo(TEMP_OBJECT);
    // 来源标识必须落在临时 bid 上，证明这条证据确实来自刚建的关系，而不是别的数据。
    assertThat(item.getSourceId()).startsWith("bid:" + TEMP_SUBJECT_BID + "|rel:")
        .endsWith("|bid:" + TEMP_OBJECT_BID);
  }

  @Test
  @DisplayName("S2 删除关系后证据消失：节点仍在，但不再返回任何三元组")
  void evidenceDisappearsAfterRelationDeleted() {
    createPair(TEMP_SUBJECT, TEMP_SUBJECT_BID, RELATION, TEMP_OBJECT, TEMP_OBJECT_BID);
    assertThat(retrieveBySubject()).as("删除前应有证据").hasSize(1);

    deleteRelation(TEMP_SUBJECT_BID, RELATION, TEMP_OBJECT_BID);

    assertThat(retrieveBySubject()).as("删除关系后不应再返回证据").isEmpty();
    // 节点还在：证明「证据消失」是关系被删导致的，不是节点被误删。
    assertThat(countNodes()).isEqualTo(2);
  }

  @Test
  @DisplayName("S3 改关系类型后证据同步：旧关系查不到，新关系能查到，来源标识随真实关系变化")
  void evidenceFollowsRelationTypeChange() {
    createPair(TEMP_SUBJECT, TEMP_SUBJECT_BID, RELATION, TEMP_OBJECT, TEMP_OBJECT_BID);
    List<Evidence> before = retrieveBySubject();
    assertThat(before).hasSize(1);
    String sourceIdBefore = before.get(0).getSourceId();

    // Neo4j 不支持直接改关系类型，只能删旧建新——elementId 必然变化，
    // 这正好可以验证 sourceId 跟着真实关系实例走，而不是缓存下来的旧值。
    deleteRelation(TEMP_SUBJECT_BID, RELATION, TEMP_OBJECT_BID);
    createRelation(TEMP_SUBJECT_BID, RENAMED_RELATION, TEMP_OBJECT_BID);

    assertThat(retrieveBySubject()).as("旧关系类型不应再命中").isEmpty();

    List<Evidence> after = retrieve(TEMP_SUBJECT, RENAMED_RELATION);
    assertThat(after).hasSize(1);
    assertThat(after.get(0).getTriple().getRelation()).isEqualTo(RENAMED_RELATION);
    assertThat(after.get(0).getContent())
        .isEqualTo(TEMP_SUBJECT + "的" + RENAMED_RELATION + "是" + TEMP_OBJECT);
    assertThat(after.get(0).getSourceId()).as("关系重建后来源标识应指向新关系实例")
        .isNotEqualTo(sourceIdBefore)
        .startsWith("bid:" + TEMP_SUBJECT_BID + "|rel:");
  }

  @Test
  @DisplayName("S4 改实体名后证据同步：旧名查不到，新名命中且文案用新名")
  void evidenceFollowsEntityRename() {
    createPair(TEMP_SUBJECT, TEMP_SUBJECT_BID, RELATION, TEMP_OBJECT, TEMP_OBJECT_BID);
    assertThat(retrieveBySubject()).hasSize(1);

    String renamed = "M3改名丙";
    renameNode(TEMP_SUBJECT_BID, renamed);

    assertThat(retrieve(TEMP_SUBJECT, RELATION)).as("旧实体名不应再命中").isEmpty();

    List<Evidence> after = retrieve(renamed, RELATION);
    assertThat(after).hasSize(1);
    assertThat(after.get(0).getTriple().getSubject()).isEqualTo(renamed);
    assertThat(after.get(0).getContent()).isEqualTo(renamed + "的" + RELATION + "是" + TEMP_OBJECT);
  }

  @Test
  @DisplayName("S5 删除实体节点后证据消失：不抛异常，也不返回残留证据")
  void evidenceDisappearsAfterNodeDeleted() {
    createPair(TEMP_SUBJECT, TEMP_SUBJECT_BID, RELATION, TEMP_OBJECT, TEMP_OBJECT_BID);
    assertThat(retrieveBySubject()).hasSize(1);

    // DETACH DELETE：连同关系一起删掉，模拟管理端删除实体。
    deleteNode(TEMP_SUBJECT_BID);

    assertThat(retrieveBySubject()).as("节点删除后不应返回证据，也不应抛异常").isEmpty();
  }

  /** 按「主语 + 初始关系」检索，作为多数用例的统一入口。 */
  private List<Evidence> retrieveBySubject() {
    return retrieve(TEMP_SUBJECT, RELATION);
  }

  private List<Evidence> retrieve(String subject, String relation) {
    return service.retrieve(List.of(subject, relation), subject + "的" + relation + "是什么");
  }

  /**
   * 建一对临时节点和一条关系。
   *
   * <p>关系类型只能以字面量出现在 Cypher 里（Neo4j 不支持参数化类型），
   * 因此这里拼字符串。可接受的原因：{@code relation} 全部是本类内部常量，
   * 没有任何外部输入；{@link #createRelation} 同样。
   */
  private void createPair(String subject, long subjectBid, String relation, String object,
      long objectBid) {
    try (Session session = driver.session()) {
      session.run("CREATE (a {name: $subject, bid: $subjectBid})-[r:`" + relation + "`]->"
              + "(b {name: $object, bid: $objectBid})",
          parameters("subject", subject, "subjectBid", subjectBid,
              "object", object, "objectBid", objectBid)).consume();
    }
  }

  /** 在已存在的两个节点之间补一条关系。 */
  private void createRelation(long subjectBid, String relation, long objectBid) {
    try (Session session = driver.session()) {
      session.run("MATCH (a {bid: $subjectBid}), (b {bid: $objectBid}) "
              + "CREATE (a)-[r:`" + relation + "`]->(b)",
          parameters("subjectBid", subjectBid, "objectBid", objectBid)).consume();
    }
  }

  /** 删除指定类型的关系，节点保留。 */
  private void deleteRelation(long subjectBid, String relation, long objectBid) {
    try (Session session = driver.session()) {
      session.run("MATCH (a {bid: $subjectBid})-[r]->(b {bid: $objectBid}) "
              + "WHERE type(r) = $relation DELETE r",
          parameters("subjectBid", subjectBid, "objectBid", objectBid,
              "relation", relation)).consume();
    }
  }

  /** 改节点名，模拟管理端编辑实体。 */
  private void renameNode(long bid, String newName) {
    try (Session session = driver.session()) {
      session.run("MATCH (n {bid: $bid}) SET n.name = $name",
          parameters("bid", bid, "name", newName)).consume();
    }
  }

  /** 删除节点及其关系，模拟管理端删除实体。 */
  private void deleteNode(long bid) {
    try (Session session = driver.session()) {
      session.run("MATCH (n {bid: $bid}) DETACH DELETE n", parameters("bid", bid)).consume();
    }
  }

  private long countNodes() {
    try (Session session = driver.session()) {
      return session.run("MATCH (n) WHERE n.bid IN $bids RETURN count(n) AS total",
          parameters("bids", List.of(TEMP_SUBJECT_BID, TEMP_OBJECT_BID)))
          .single().get("total").asLong();
    }
  }

  /** 按临时 bid 区间清理，不用名字匹配——名字被用例改过也能清掉。 */
  private static void cleanTempNodes() {
    try (Session session = driver.session()) {
      session.run("MATCH (n) WHERE n.bid IN $bids DETACH DELETE n",
          parameters("bids", List.of(TEMP_SUBJECT_BID, TEMP_OBJECT_BID))).consume();
    }
  }
}
