package com.example.springboot.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 为鉴权集成测试准备三个<b>专用</b>测试账号（幂等、增量、不删除任何数据）。
 *
 * <p><b>为什么不复用既有账号</b>：既有账号的口令属于用户私有信息，读取或猜测都不合规；
 * M5 的做法也是「新建隔离账号 + 运行时随机口令」。这里沿用同一原则，但把隔离成本降到最低：
 * 只在开发库里新增三个带 {@code it_} 前缀的账号，口令每次运行随机生成，
 * 用 BCrypt 落库，明文只写进 {@code target/}（不会进仓库）。
 *
 * <p><b>增量保证</b>：只做 {@code INSERT ... ON DUPLICATE KEY UPDATE}，
 * 不 {@code DELETE}、不 {@code TRUNCATE}、不触碰其他任何行。
 *
 * <p>用法（在 {@code backend} 目录，先 {@code mvn test-compile}）：
 * <pre>
 *   java -cp "target/test-classes;target/classes;target/test-lib/*" \
 *        com.example.springboot.support.TestAccountProvisioner
 * </pre>
 * 成功后写出 {@code target/it-accounts.properties}，供启动脚本读取环境变量。
 */
public final class TestAccountProvisioner {

  /** 超级管理员账号（adminType='1'）。 */
  public static final String SUPER_ACCOUNT = "it_super";

  /** 普通管理员账号（adminType='0'）。 */
  public static final String ADMIN_ACCOUNT = "it_admin";

  /** 小程序用户手机号（userStatus='0' 才是启用）。 */
  public static final String WECHAT_PHONE = "13900000001";

  /** 明文口令输出位置：只落在构建目录，不进版本库。 */
  private static final Path OUTPUT = Path.of("target", "it-accounts.properties");

  private static final SecureRandom RANDOM = new SecureRandom();

  private TestAccountProvisioner() {
  }

  public static void main(String[] args) throws Exception {
    String url = requireEnv("SPRING_DATASOURCE_URL", null);
    if (url == null || url.isBlank()) {
      url = "jdbc:mysql://127.0.0.1:3306/smartques"
          + "?characterEncoding=utf-8&useSSL=false&allowPublicKeyRetrieval=true"
          + "&serverTimezone=Asia/Shanghai";
    }
    String user = env("DB_USER", "root");
    String password = requireEnv("DB_PASSWORD", null);
    if (password == null) {
      throw new IllegalStateException("缺少 DB_PASSWORD（应先加载 .env）");
    }

    BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    Map<String, String> credentials = new LinkedHashMap<>();

    String superPassword = randomPassword();
    String adminPassword = randomPassword();
    String wechatPassword = randomPassword();

    try (Connection connection = DriverManager.getConnection(url, user, password)) {
      upsertWebUser(connection, encoder, SUPER_ACCOUNT, "集成测试超管", "13900000002",
          "1", superPassword);
      upsertWebUser(connection, encoder, ADMIN_ACCOUNT, "集成测试普管", "13900000003",
          "0", adminPassword);
      upsertWechatUser(connection, encoder, WECHAT_PHONE, "集成测试小程序用户", wechatPassword);
    }

    credentials.put("SMARTQA_TEST_SUPER_ACCOUNT", SUPER_ACCOUNT);
    credentials.put("SMARTQA_TEST_SUPER_PASSWORD", superPassword);
    credentials.put("SMARTQA_TEST_ADMIN_ACCOUNT", ADMIN_ACCOUNT);
    credentials.put("SMARTQA_TEST_ADMIN_PASSWORD", adminPassword);
    credentials.put("SMARTQA_TEST_WECHAT_PHONE", WECHAT_PHONE);
    credentials.put("SMARTQA_TEST_WECHAT_PASSWORD", wechatPassword);
    writeCredentials(credentials);

    System.out.println("[账号] 已就绪：" + SUPER_ACCOUNT + " / " + ADMIN_ACCOUNT + " / "
        + WECHAT_PHONE + "，口令写入 " + OUTPUT.toAbsolutePath().normalize());
  }

  private static void upsertWebUser(Connection connection, BCryptPasswordEncoder encoder,
      String account, String name, String phone, String adminType, String rawPassword)
      throws SQLException {
    String sql = "INSERT INTO web_user (name, account, phone, head, email, registerTime,"
        + " adminType, password) VALUES (?, ?, ?, NULL, NULL, ?, ?, ?)"
        + " ON DUPLICATE KEY UPDATE name = VALUES(name), phone = VALUES(phone),"
        + " adminType = VALUES(adminType), password = VALUES(password)";
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, name);
      statement.setString(2, account);
      statement.setString(3, phone);
      statement.setObject(4, LocalDateTime.now());
      statement.setString(5, adminType);
      statement.setString(6, encoder.encode(rawPassword));
      statement.executeUpdate();
    }
  }

  private static void upsertWechatUser(Connection connection, BCryptPasswordEncoder encoder,
      String phone, String name, String rawPassword) throws SQLException {
    // userStatus='0' 表示启用（见 WeChatManageMapper：disable_user 写 '1'，able_user 写 '0'）。
    String sql = "INSERT INTO wechat_users (weChatName, phone, userStatus, registerTime,"
        + " profilePicture, password, cause) VALUES (?, ?, '0', ?, NULL, ?, NULL)"
        + " ON DUPLICATE KEY UPDATE weChatName = VALUES(weChatName), userStatus = '0',"
        + " password = VALUES(password)";
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, name);
      statement.setString(2, phone);
      statement.setObject(3, LocalDateTime.now());
      statement.setString(4, encoder.encode(rawPassword));
      statement.executeUpdate();
    }
  }

  private static void writeCredentials(Map<String, String> credentials) throws IOException {
    StringBuilder builder = new StringBuilder("# 运行时生成，仅供本次集成测试使用，勿提交\n");
    credentials.forEach((key, value) -> builder.append(key).append('=').append(value).append('\n'));
    Files.createDirectories(OUTPUT.getParent());
    Files.writeString(OUTPUT, builder.toString(), StandardCharsets.UTF_8);
  }

  /** 生成 16 位随机口令，包含大小写字母与数字（满足常见口令策略）。 */
  private static String randomPassword() {
    String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    StringBuilder builder = new StringBuilder("It");
    for (int i = 0; i < 14; i++) {
      builder.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
    }
    return builder.toString();
  }

  private static String env(String key, String fallback) {
    String value = System.getenv(key);
    return value == null || value.isBlank() ? fallback : value;
  }

  private static String requireEnv(String key, String fallback) {
    return env(key, fallback);
  }
}
