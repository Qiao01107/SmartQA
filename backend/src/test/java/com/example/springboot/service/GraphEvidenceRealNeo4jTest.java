package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.springboot.dto.Evidence;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;

/**
 * 图谱证据真实 Neo4j 集成测试（只读）。
 *
 * <p>凭据只从环境变量读取（{@code NEO4J_URI / NEO4J_USER / NEO4J_PASSWORD}），
 * 未配置时整类跳过——不伪造「已通过真实图谱测试」的结论。
 * 库中没有夹具数据（{@code database/it-graph-fixture.cypher}）时同样跳过，并在跳过原因里说明。
 *
 * <p>只读保证：全部查询都是 {@code MATCH ... RETURN}，没有任何写操作；
 * 同名实体消歧无法在真实库上构造（禁止改图），由 {@code GraphEvidenceServiceTest} 的
 * Mock 用例覆盖，本类不重复造假数据。
 */
@EnabledIfEnvironmentVariable(named = "NEO4J_PASSWORD", matches = ".+")
class GraphEvidenceRealNeo4jTest {

  private static Driver driver;
  private static GraphEvidenceService service;

  @BeforeAll
  static void setUp() {
    String uri = System.getenv().getOrDefault("NEO4J_URI", "bolt://127.0.0.1:7687");
    String user = System.getenv().getOrDefault("NEO4J_USER", "neo4j");
    driver = GraphDatabase.driver(uri, AuthTokens.basic(user, System.getenv("NEO4J_PASSWORD")),
        Config.builder().withConnectionTimeout(5, java.util.concurrent.TimeUnit.SECONDS).build());
    service = new GraphEvidenceService(driver, new QueryNormalizer());
  }

  @AfterAll
  static void tearDown() {
    if (driver != null) {
      driver.close();
    }
  }

  @Test
  @DisplayName("G1 出向关系：张三的职称 → 真实 bid 与三元组")
  void outgoingRelation() {
    List<Evidence> evidence = service.retrieve(List.of("张三", "职称"), "张三的职称是什么");

    assertThat(evidence).isNotEmpty();
    Evidence first = evidence.get(0);
    assertThat(first.getContent()).isEqualTo("张三的职称是教授");
    assertThat(first.getSourceId()).startsWith("bid:1|rel:").endsWith("|bid:2");
    // 与统一检索链路派生规则一致：调试接口与 /qa/ask 对同一枚三元组必须给出同一个 ID。
    assertThat(first.getEvidenceId()).startsWith("EV-");
    assertThat(first.getTriple().getDirection()).isEqualTo(GraphEvidenceService.DIRECTION_OUTGOING);
    assertThat(first.getTriple().getRelation()).isEqualTo("职称");
    assertThat(first.getTriple().getSubjectBid()).isEqualTo(1L);
  }

  @Test
  @DisplayName("G2 入向关系：谁属于计算机学院 → 张三")
  void incomingRelation() {
    List<Evidence> evidence = service.retrieve(List.of("所属", "计算机学院"), "谁属于计算机学院");

    assertThat(evidence).isNotEmpty();
    Evidence first = evidence.get(0);
    assertThat(first.getContent()).isEqualTo("张三的所属是计算机学院");
    assertThat(first.getTriple().getDirection()).isEqualTo(GraphEvidenceService.DIRECTION_INCOMING);
    assertThat(first.getTriple().getSubject()).isEqualTo("张三");
    assertThat(first.getTriple().getObject()).isEqualTo("计算机学院");
  }

  @Test
  @DisplayName("G3 同关系不同主体：李四的职称 → 副教授，不串张三的数据")
  void sameRelationDifferentSubject() {
    List<Evidence> evidence = service.retrieve(List.of("李四", "职称"), "李四的职称是什么");
    // 本条断言依赖 database/it-graph-fixture.cypher 里的「李四/副教授」：
    // 库里没导夹具时跳过并给出补齐方式，避免把环境缺数据误报成代码回归。
    Assumptions.assumeTrue(!evidence.isEmpty(),
        "真实图库缺少测试夹具数据（李四/副教授）：请先导入 database/it-graph-fixture.cypher");

    assertThat(evidence).hasSize(1);
    Evidence first = evidence.get(0);
    assertThat(first.getContent()).isEqualTo("李四的职称是副教授");
    assertThat(first.getSourceId()).startsWith("bid:4|rel:").endsWith("|bid:5");
    assertThat(first.getTriple().getSubject()).isEqualTo("李四");
    assertThat(first.getTriple().getSubjectBid()).isEqualTo(4L);
    assertThat(first.getTriple().getObject()).isEqualTo("副教授");
    assertThat(first.getTriple().getObjectBid()).isEqualTo(5L);
    assertThat(first.getTriple().getRelation()).isEqualTo("职称");
  }

  @Test
  @DisplayName("G8 出向所属：张三的所属 → 计算机学院（与 G2 入向互为对照）")
  void outgoingBelonging() {
    List<Evidence> evidence = service.retrieve(List.of("张三", "所属"), "张三的所属是什么");

    assertThat(evidence).hasSize(1);
    Evidence first = evidence.get(0);
    assertThat(first.getContent()).isEqualTo("张三的所属是计算机学院");
    assertThat(first.getSourceId()).startsWith("bid:1|rel:").endsWith("|bid:3");
    assertThat(first.getTriple().getDirection()).isEqualTo(GraphEvidenceService.DIRECTION_OUTGOING);
    assertThat(first.getTriple().getSubject()).isEqualTo("张三");
    assertThat(first.getTriple().getObject()).isEqualTo("计算机学院");
  }

  @Test
  @DisplayName("G9 第二跳主体：计算机学院开设什么 → 软件工程")
  void secondEntityAsSubject() {
    List<Evidence> evidence = service.retrieve(List.of("计算机学院", "开设"),
        "计算机学院开设什么专业");

    assertThat(evidence).hasSize(1);
    Evidence first = evidence.get(0);
    // 动词性关系走句式映射：不能说成「计算机学院的开设是软件工程」。
    assertThat(first.getContent()).isEqualTo("计算机学院开设软件工程");
    assertThat(first.getSourceId()).startsWith("bid:3|rel:").endsWith("|bid:6");
    assertThat(first.getTriple().getDirection()).isEqualTo(GraphEvidenceService.DIRECTION_OUTGOING);
    assertThat(first.getTriple().getSubject()).isEqualTo("计算机学院");
    assertThat(first.getTriple().getRelation()).isEqualTo("开设");
    assertThat(first.getTriple().getObject()).isEqualTo("软件工程");
  }

  @Test
  @DisplayName("G10 入向开设：谁开设了软件工程 → 计算机学院")
  void incomingTeaching() {
    List<Evidence> evidence = service.retrieve(List.of("开设", "软件工程"),
        "谁开设了软件工程");

    assertThat(evidence).hasSize(1);
    Evidence first = evidence.get(0);
    assertThat(first.getTriple().getDirection()).isEqualTo(GraphEvidenceService.DIRECTION_INCOMING);
    assertThat(first.getTriple().getSubject()).isEqualTo("计算机学院");
    assertThat(first.getTriple().getSubjectBid()).isEqualTo(3L);
    assertThat(first.getTriple().getRelation()).isEqualTo("开设");
    assertThat(first.getTriple().getObject()).isEqualTo("软件工程");
    assertThat(first.getTriple().getObjectBid()).isEqualTo(6L);
    // 入向只改变查询起点，三元组主语仍是真实关系起点（计算机学院），不是被问的软件工程。
    assertThat(first.getContent()).isEqualTo("计算机学院开设软件工程");
  }

  @Test
  @DisplayName("G12 无「谁」字的入向问法：软件工程是哪个学院开设的 → 反向兜底命中")
  void incomingWithoutQuestionWord() {
    // 方向判断只认「谁 / 哪位」，这句问法不带这类词，首轮按出向查为空；
    // 反向兜底应补出同一条真实三元组，且方向标记为入向。
    List<Evidence> evidence = service.retrieve(List.of("开设", "软件工程"),
        "软件工程是哪个学院开设的");

    assertThat(evidence).hasSize(1);
    Evidence first = evidence.get(0);
    assertThat(first.getTriple().getDirection()).isEqualTo(GraphEvidenceService.DIRECTION_INCOMING);
    assertThat(first.getTriple().getSubject()).isEqualTo("计算机学院");
    assertThat(first.getTriple().getObject()).isEqualTo("软件工程");
    assertThat(first.getContent()).isEqualTo("计算机学院开设软件工程");
    // 兜底只换查询方向，来源标识仍须是库内真实关系实例。
    assertThat(first.getSourceId()).startsWith("bid:3|rel:").endsWith("|bid:6");
  }

  @Test
  @DisplayName("G13 反向兜底不放宽真实性：双向都无关系时仍返回空")
  void fallbackKeepsEmptyWhenBothDirectionsEmpty() {
    // 王五在库里没有一跳关系，正反两轮都应查不到，不能因为兜底就编出证据。
    assertThat(service.retrieve(List.of("职称", "王五"), "王五的职称是什么")).isEmpty();
  }

  @Test
  @DisplayName("G11 全库一致性：每条真实关系的三元组都能被原样检回")
  void everyRealRelationIsRetrievable() {
    List<RelationRow> rows = loadAllRelations();
    assertThat(rows).as("种子图谱应至少有一条带 bid 的关系").isNotEmpty();

    for (RelationRow row : rows) {
      List<Evidence> evidence = service.retrieve(
          List.of(row.subject(), row.relation()), row.subject() + "的" + row.relation() + "是什么");

      assertThat(evidence)
          .as("关系 %s-[%s]->%s 应能按实体+关系词检回", row.subject(), row.relation(), row.object())
          .anySatisfy(item -> {
            assertThat(item.getTriple().getSubject()).isEqualTo(row.subject());
            assertThat(item.getTriple().getRelation()).isEqualTo(row.relation());
            assertThat(item.getTriple().getObject()).isEqualTo(row.object());
            // 来源标识必须由库内真实 bid 与 elementId 拼成，不能是占位值。
            assertThat(item.getSourceId()).isEqualTo(
                "bid:" + row.subjectBid() + "|rel:" + row.relationId() + "|bid:" + row.objectBid());
          });
    }
  }

  /** 直接读库内的真实关系，用于与检索结果逐条比对。 */
  private List<RelationRow> loadAllRelations() {
    try (var session = driver.session()) {
      var result = session.run(
          "MATCH (a)-[r]->(b) WHERE a.bid IS NOT NULL AND b.bid IS NOT NULL "
              + "RETURN a.name AS subject, a.bid AS subjectBid, type(r) AS relation, "
              + "elementId(r) AS relationId, b.name AS object, b.bid AS objectBid "
              + "ORDER BY subjectBid, relation, objectBid");
      List<RelationRow> rows = new java.util.ArrayList<>();
      while (result.hasNext()) {
        var record = result.next();
        rows.add(new RelationRow(record.get("subject").asString(),
            record.get("subjectBid").asLong(), record.get("relation").asString(),
            record.get("relationId").asString(), record.get("object").asString(),
            record.get("objectBid").asLong()));
      }
      return rows;
    }
  }

  private record RelationRow(String subject, long subjectBid, String relation, String relationId,
                             String object, long objectBid) {
  }

  @Test
  @DisplayName("G4 不存在实体：王五的职称 → 空来源，不借用张三的数据")
  void unknownEntityReturnsEmpty() {
    assertThat(service.retrieve(List.of("王五", "职称"), "王五的职称是什么")).isEmpty();
  }

  @Test
  @DisplayName("G5 多分支：张三的职称和所属 → 两条独立三元组")
  void multiBranchRelations() {
    List<Evidence> evidence = service.retrieve(List.of("张三", "职称", "所属"),
        "张三的职称和所属学院是什么");

    assertThat(evidence).hasSize(2);
    assertThat(evidence).extracting(Evidence::getContent)
        .containsExactlyInAnyOrder("张三的职称是教授", "张三的所属是计算机学院");
  }

  @Test
  @DisplayName("G6 问题未提及的关系不返回：张三的邮箱 → 空")
  void unmentionedRelationReturnsEmpty() {
    assertThat(service.retrieve(List.of("张三", "邮箱"), "张三的邮箱是什么")).isEmpty();
  }

  @Test
  @DisplayName("G7 Neo4j 不可用：异常向上抛出，不伪装成「无知识」")
  void unavailableNeo4jThrows() {
    Driver broken = GraphDatabase.driver("bolt://127.0.0.1:1", AuthTokens.none(),
        Config.builder().withConnectionTimeout(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            .withMaxConnectionLifetime(5, java.util.concurrent.TimeUnit.SECONDS).build());
    try {
      GraphEvidenceService brokenService = new GraphEvidenceService(broken, new QueryNormalizer());
      assertThatThrownBy(() -> brokenService.retrieve(List.of("张三", "职称"), "张三的职称是什么"))
          .isInstanceOf(RuntimeException.class);
    } finally {
      broken.close();
    }
  }
}
