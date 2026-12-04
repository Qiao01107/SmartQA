package com.example.springboot.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.neo4j.configuration.GraphDatabaseSettings;
import org.neo4j.configuration.connectors.BoltConnector;
import org.neo4j.configuration.helpers.SocketAddress;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.neo4j.harness.Neo4j;
import org.neo4j.harness.Neo4jBuilders;

/**
 * 本地真实 Neo4j 实例（测试专用，独立进程）。
 *
 * <p><b>为什么需要它</b>：项目的 Spring 集成测试要求存在真实 Neo4j（{@code Neo4jConfig}
 * 在缺少 {@code NEO4J_PASSWORD} 时拒绝启动），而开发机可能没有安装 Neo4j 或 Docker 未运行。
 * 本类用 Neo4j 官方 harness 起一个<b>真实</b>图数据库引擎（真实事务、真实 Cypher、真实 Bolt），
 * 并导入 {@code database/it-graph-fixture.cypher}，让整套集成测试跑在可复现的环境上。
 *
 * <p><b>这不是 Mock</b>：查询会被真实执行、结果来自真实存储；只是实例由测试进程自己拉起，
 * 而不是由运维预先安装。区别在于「谁负责启动」，不在于「是否真实」。
 *
 * <p>用法（在 {@code backend} 目录）：
 * <pre>
 *   mvn -q test-compile
 *   mvn -q dependency:build-classpath -Dmdep.outputFile=target/test-cp.txt
 *   java -cp "target/test-classes;target/classes;$(cat target/test-cp.txt)" \
 *        com.example.springboot.support.Neo4jDevServer
 * </pre>
 * 启动后监听 {@code bolt://127.0.0.1:7687}（认证关闭，密码任意），
 * 供 {@code NEO4J_URI/NEO4J_USER/NEO4J_PASSWORD} 指向它。
 */
public final class Neo4jDevServer {

  /** 默认 Bolt 端口，与 {@code Neo4jConfig} 的默认值保持一致。 */
  public static final int BOLT_PORT = 7687;

  /** 夹具相对 backend 模块的位置。 */
  private static final Path FIXTURE = Path.of("..", "database", "it-graph-fixture.cypher");

  private Neo4jDevServer() {
  }

  public static void main(String[] args) throws Exception {
    int port = args.length > 0 ? Integer.parseInt(args[0]) : BOLT_PORT;
    Neo4j neo4j = start(port);
    try {
      int statements = loadFixture(port, FIXTURE);
      System.out.println("[Neo4j] 已就绪：bolt://127.0.0.1:" + port
          + "，夹具语句 " + statements + " 条，认证关闭（密码任意）");
      // 常驻，直到进程被终止。
      new CountDownLatch(1).await();
    } finally {
      neo4j.close();
    }
  }

  /**
   * 启动一个嵌入式真实实例（供其他测试在同一 JVM 内复用）。
   *
   * @param port Bolt 端口；0 表示随机端口
   */
  public static Neo4j start(int port) {
    return Neo4jBuilders.newInProcessBuilder()
        // 只需要 Bolt，不需要 HTTP 界面，减少启动时间与端口占用。
        .withDisabledServer()
        .withConfig(BoltConnector.enabled, true)
        .withConfig(BoltConnector.listen_address, new SocketAddress("127.0.0.1", port))
        .withConfig(GraphDatabaseSettings.auth_enabled, false)
        .build();
  }

  /** 导入夹具：去掉 {@code //} 注释后按分号切分语句。 */
  public static int loadFixture(int port, Path fixture) throws IOException {
    if (!Files.exists(fixture)) {
      throw new IOException("图谱夹具不存在：" + fixture.toAbsolutePath().normalize());
    }
    List<String> statements = splitStatements(
        Files.readString(fixture, StandardCharsets.UTF_8));
    try (Driver driver = GraphDatabase.driver("bolt://127.0.0.1:" + port, AuthTokens.none());
        Session session = driver.session()) {
      for (String statement : statements) {
        session.run(statement).consume();
      }
    }
    return statements.size();
  }

  /** 逐行剔除注释，再按分号切分（夹具里没有字符串内含分号的语句）。 */
  static List<String> splitStatements(String script) {
    List<String> statements = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (String line : script.split("\\R")) {
      String trimmed = line.trim();
      if (trimmed.isEmpty() || trimmed.startsWith("//")) {
        continue;
      }
      current.append(line).append('\n');
      if (trimmed.endsWith(";")) {
        String statement = current.toString().trim();
        statements.add(statement.substring(0, statement.length() - 1));
        current.setLength(0);
      }
    }
    String tail = current.toString().trim();
    if (!tail.isEmpty()) {
      statements.add(tail);
    }
    return statements;
  }
}
