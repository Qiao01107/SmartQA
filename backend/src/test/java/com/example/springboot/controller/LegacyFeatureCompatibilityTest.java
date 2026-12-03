package com.example.springboot.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.springboot.security.AuthPrincipal;
import com.example.springboot.security.JwtService;
import com.example.springboot.security.Roles;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 旧功能兼容性测试：小程序收藏与问题反馈。
 *
 * <p>为什么单独测：M2 引入了 qa_session/qa_message 与会话归属校验，
 * 并改动了 {@code SecurityConfig} 的端点清单。任务书要求「收藏与反馈兼容」，
 * 即这两组既有接口在新安全配置下仍保持原有路径、原请求体、原响应格式，
 * 且仍然只能操作本人数据（{@code AuthContext.requireSelf}）。
 *
 * <p>数据清理：所有测试数据使用带固定前缀的问题文本，按 phone + question 精确删除，
 * 不触碰库中已有收藏与反馈记录（如 13700000188 的历史数据）。
 */
@SpringBootTest
@AutoConfigureMockMvc
class LegacyFeatureCompatibilityTest {

  private static final String USER_A = "13700000099";
  private static final String USER_B = "13800138000";
  private static final String TAG = "M4兼容性测试";

  @Autowired
  private MockMvc mockMvc;

  @Autowired
  private JwtService jwtService;

  @Autowired
  private JdbcTemplate jdbcTemplate;

  private final List<String[]> createdCollectibles = new ArrayList<>();

  private final List<String[]> createdFeedback = new ArrayList<>();

  @AfterEach
  void cleanUp() {
    for (String[] row : createdCollectibles) {
      jdbcTemplate.update("DELETE FROM user_collectible WHERE phone = ? AND question = ?",
          row[0], row[1]);
    }
    createdCollectibles.clear();
    for (String[] row : createdFeedback) {
      jdbcTemplate.update("DELETE FROM feedback_users WHERE phone = ? AND question = ?",
          row[0], row[1]);
    }
    createdFeedback.clear();
  }

  private String bearer(String identity) {
    String token = jwtService.issue(
        jwtService.newPrincipal(identity, Roles.WECHAT_USER, AuthPrincipal.TYPE_WECHAT));
    return "Bearer " + token;
  }

  @Test
  @DisplayName("收藏：未认证返回 401（安全配置仍覆盖旧接口）")
  void collectibleRequiresAuthentication() throws Exception {
    mockMvc.perform(post("/collectible").contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_A + "\"}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  @DisplayName("收藏：添加 → 判断 → 列表 → 取消，全流程对本人可用且响应字段不变")
  void collectibleLifecycleForOwner() throws Exception {
    String question = TAG + "-收藏问题";
    String reply = "收藏答案";
    createdCollectibles.add(new String[]{USER_A, question});

    mockMvc.perform(post("/add_collectible").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_A + "\",\"question\":\"" + question
                + "\",\"reply\":\"" + reply + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").value(true));

    mockMvc.perform(post("/get_collectible").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_A + "\",\"question\":\"" + question
                + "\",\"reply\":\"" + reply + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").value(true));

    // 列表保持旧结构：数组元素含 phone / question / reply / collectDate 四个字段。
    mockMvc.perform(post("/collectible").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_A + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.question == '" + question + "')].phone").value(USER_A))
        .andExpect(jsonPath("$[?(@.question == '" + question + "')].reply").value(reply))
        .andExpect(jsonPath("$[?(@.question == '" + question + "')].collectDate").exists());

    mockMvc.perform(post("/remove_collectible").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_A + "\",\"question\":\"" + question
                + "\",\"reply\":\"" + reply + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").value(true));

    mockMvc.perform(post("/get_collectible").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_A + "\",\"question\":\"" + question
                + "\",\"reply\":\"" + reply + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").value(false));
  }

  @Test
  @DisplayName("收藏：令牌身份与请求体 phone 不一致 → 403，且不写入他人数据")
  void collectibleRejectsCrossUserClaim() throws Exception {
    String question = TAG + "-越权收藏";

    mockMvc.perform(post("/add_collectible").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_B + "\",\"question\":\"" + question
                + "\",\"reply\":\"x\"}"))
        .andExpect(status().isForbidden());

    Integer leaked = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM user_collectible WHERE phone = ? AND question = ?",
        Integer.class, USER_B, question);
    assertThat(leaked).isZero();
  }

  @Test
  @DisplayName("反馈：提交 → 查看，本人可用；重复提交同一问题返回 false（旧行为）")
  void feedbackLifecycleForOwner() throws Exception {
    String question = TAG + "-反馈问题";
    createdFeedback.add(new String[]{USER_A, question});

    mockMvc.perform(post("/wechat_feedback").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_A + "\",\"question\":\"" + question
                + "\",\"opinion\":\"回答不准确\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").value(true));

    mockMvc.perform(post("/wechat_feedbackView").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_A + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.question == '" + question + "')].opinion")
            .value("回答不准确"))
        .andExpect(jsonPath("$[?(@.question == '" + question + "')].status").value("0"));

    // 同一用户对同一问题重复反馈，服务层按旧逻辑返回 false，不新增记录。
    mockMvc.perform(post("/wechat_feedback").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_A + "\",\"question\":\"" + question
                + "\",\"opinion\":\"重复提交\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").value(false));

    Integer rows = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM feedback_users WHERE phone = ? AND question = ?",
        Integer.class, USER_A, question);
    assertThat(rows).isEqualTo(1);
  }

  @Test
  @DisplayName("反馈：查看他人反馈 → 403；未认证 → 401")
  void feedbackRejectsCrossUserAccess() throws Exception {
    mockMvc.perform(post("/wechat_feedbackView").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_B + "\"}"))
        .andExpect(status().isForbidden());

    mockMvc.perform(post("/wechat_feedbackView").contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_A + "\"}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  @DisplayName("收藏：他人收藏不出现在本人列表中（数据隔离未被会话改造破坏）")
  void collectibleIsIsolatedPerUser() throws Exception {
    String question = TAG + "-隔离收藏";
    createdCollectibles.add(new String[]{USER_B, question});

    mockMvc.perform(post("/add_collectible").header("Authorization", bearer(USER_B))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_B + "\",\"question\":\"" + question
                + "\",\"reply\":\"B的答案\"}"))
        .andExpect(status().isOk());

    mockMvc.perform(post("/collectible").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\":\"" + USER_A + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.question == '" + question + "')]").isEmpty());
  }
}
