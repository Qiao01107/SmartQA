package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.springboot.dto.Evidence;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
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
