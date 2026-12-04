package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 增量迁移的真实库校验（M9）。
 *
 * <p>两件事只有连上真实库才能证明：
 * <ol>
 *   <li>迁移脚本声明的表、列、唯一索引确实存在于当前库；</li>
 *   <li>迁移脚本本身不含任何破坏性语句（DROP / TRUNCATE / DELETE / 对既有表的 ALTER）——
 *       "只增不改"不能靠自觉，必须能被机器检查。</li>
 * </ol>
 */
@SpringBootTest
class SchemaMigrationIntegrationTest {

  private static final Path MIGRATION =
      Path.of("..", "database", "migration-qa-session-and-reliability.sql");

  @Autowired
  private JdbcTemplate jdbcTemplate;

  private int count(String sql, Object... args) {
    Integer value = jdbcTemplate.queryForObject(sql, Integer.class, args);
    return value == null ? 0 : value;
  }

  @Test
  @DisplayName("迁移表齐全：qa_session / qa_message / answer_evidence / model_call_event")
  void migrationTablesExist() {
    for (String table : List.of("qa_session", "qa_message", "answer_evidence", "model_call_event")) {
      int exists = count("SELECT COUNT(*) FROM information_schema.tables "
          + "WHERE table_schema = DATABASE() AND table_name = ?", table);
      assertThat(exists).as("表 %s 应存在", table).isEqualTo(1);
    }
  }

  @Test
  @DisplayName("幂等依赖的唯一索引真实存在：(session_id, request_id, role)")
  void uniqueIndexExists() {
    Integer indexCount = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM information_schema.statistics "
            + "WHERE table_schema = DATABASE() AND table_name = 'qa_message' "
            + "AND index_name = 'uk_qa_message_request' AND non_unique = 0",
        Integer.class);
    assertThat(indexCount).isNotNull().isPositive();

    List<String> columns = jdbcTemplate.queryForList(
        "SELECT column_name FROM information_schema.statistics "
            + "WHERE table_schema = DATABASE() AND table_name = 'qa_message' "
            + "AND index_name = 'uk_qa_message_request' ORDER BY seq_in_index",
        String.class);
    assertThat(columns).containsExactly("session_id", "request_id", "role");
  }

  @Test
  @DisplayName("上下文代次列存在：重置靠 context_epoch 过滤，而不是删除历史")
  void contextEpochColumnExists() {
    int exists = count("SELECT COUNT(*) FROM information_schema.columns "
        + "WHERE table_schema = DATABASE() AND table_name = 'qa_session' "
        + "AND column_name = 'context_epoch'");
    assertThat(exists).isEqualTo(1);
  }

  @Test
  @DisplayName("会话归属外键指向 wechat_users(phone) 且为 RESTRICT（审计数据不可级联删除）")
  void ownerForeignKeyIsRestrict() {
    List<String> rules = jdbcTemplate.queryForList(
        "SELECT delete_rule FROM information_schema.referential_constraints "
            + "WHERE constraint_schema = DATABASE() AND table_name = 'qa_session' "
            + "AND constraint_name = 'fk_qa_session_owner'",
        String.class);
    assertThat(rules).containsExactly("RESTRICT");
  }

  @Test
  @DisplayName("迁移脚本只做增量：不含 DROP / TRUNCATE / DELETE / 对既有表的 ALTER")
  void migrationScriptIsAdditiveOnly() throws IOException {
    assertThat(Files.exists(MIGRATION)).as("迁移脚本应存在：%s", MIGRATION).isTrue();
    String executable = stripComments(Files.readString(MIGRATION, StandardCharsets.UTF_8))
        .toUpperCase(Locale.ROOT);

    assertThat(executable).doesNotContain("DROP TABLE", "TRUNCATE", "DELETE FROM");
    // 允许 CREATE TABLE IF NOT EXISTS；不允许修改已在用的业务表。
    assertThat(executable).doesNotContain("ALTER TABLE `CHATTING`", "ALTER TABLE `QUESTION`",
        "ALTER TABLE `WECHAT_USERS`");
  }

  /** 去掉 {@code --} 行注释与空行，避免注释里提到的关键字造成误判。 */
  private static String stripComments(String sql) {
    StringBuilder builder = new StringBuilder();
    for (String line : sql.split("\\R")) {
      String trimmed = line.trim();
      if (trimmed.isEmpty() || trimmed.startsWith("--") || trimmed.startsWith("//")) {
        continue;
      }
      builder.append(line).append('\n');
    }
    return builder.toString();
  }
}
