package com.example.springboot.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import org.springframework.test.web.servlet.MvcResult;

/**
 * 真实 HTTP 契约测试（M2/M4 联调）：走完整 Spring Security 过滤链与真实 MySQL/Neo4j。
 *
 * <p>为什么不用 curl：MockMvc 会经过同一套 JWT 过滤器与授权规则，
 * 既能验证 401/403，又能自动清理测试产生的会话数据，不依赖手工启动进程。
 *
 * <p>覆盖：/qa/ask、/qa/llm/ask、/apart、会话创建/追问/重置/历史/跨用户访问、
 * 原有接口响应格式不变。
 */
@SpringBootTest
@AutoConfigureMockMvc
class QaHttpIntegrationTest {

  private static final String USER_A = "13700000099";
  private static final String USER_B = "13800138000";

  @Autowired
  private MockMvc mockMvc;

  @Autowired
  private JwtService jwtService;

  @Autowired
  private JdbcTemplate jdbcTemplate;

  private final List<String> createdSessions = new ArrayList<>();

  @AfterEach
  void cleanUp() {
    for (String sessionId : createdSessions) {
      jdbcTemplate.update("DELETE FROM answer_evidence WHERE message_id IN "
          + "(SELECT message_id FROM qa_message WHERE session_id = ?)", sessionId);
      jdbcTemplate.update("DELETE FROM qa_message WHERE session_id = ?", sessionId);
      jdbcTemplate.update("DELETE FROM qa_session WHERE session_id = ?", sessionId);
    }
    createdSessions.clear();
  }

  private String token(String identity) {
    return jwtService.issue(
        jwtService.newPrincipal(identity, Roles.WECHAT_USER, AuthPrincipal.TYPE_WECHAT));
  }

  private String bearer(String identity) {
    return "Bearer " + token(identity);
  }

  @Test
  @DisplayName("未认证：/qa/ask 返回 401，不进入业务服务")
  void unauthenticatedIsRejected() throws Exception {
    mockMvc.perform(post("/qa/ask").contentType(MediaType.APPLICATION_JSON)
            .content("{\"question\":\"计算机由什么组成\"}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  @DisplayName("FAQ 直答：/qa/ask 返回 DIRECT，且不带会话字段（保持旧契约）")
  void directAnswerKeepsLegacyContract() throws Exception {
    mockMvc.perform(post("/qa/ask").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"question\":\"计算机由什么组成\",\"requestId\":\"http-1\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SUCCESS"))
        .andExpect(jsonPath("$.answerMode").value("DIRECT"))
        .andExpect(jsonPath("$.resultType").value("DIRECT"))
        .andExpect(jsonPath("$.answer").value("计算机由硬件系统和软件系统组成"))
        .andExpect(jsonPath("$.sessionId").doesNotExist())
        .andExpect(jsonPath("$.evidence[0].sourceId").value("1"));
  }

  @Test
  @DisplayName("别名 /qa/llm/ask：行为与 /qa/ask 完全一致（图谱直答）")
  void aliasBehavesTheSame() throws Exception {
    mockMvc.perform(post("/qa/llm/ask").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"question\":\"计算机学院开设了什么专业\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SUCCESS"))
        .andExpect(jsonPath("$.answerMode").value("DIRECT"))
        // 动词性关系按句式模板渲染（M3）：计算机学院-[开设]->软件工程。
        .andExpect(jsonPath("$.answer").value("计算机学院开设软件工程"));
  }

  @Test
  @DisplayName("问「特点」不再被「什么是软件工程」的定义顶替：要么答该方面，要么说明已收录哪些方面")
  void facetQuestionIsNotAnsweredByUnrelatedTemplate() throws Exception {
    mockMvc.perform(post("/qa/ask").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"question\":\"软件工程的特点是什么\",\"requestId\":\"http-facet-miss\"}"))
        .andExpect(status().isOk())
        // 无论图谱里有没有「特点」，都不能拿定义来凑数。
        .andExpect(jsonPath("$.answer", org.hamcrest.Matchers.not(
            org.hamcrest.Matchers.containsString("研究用工程化方法"))))
        .andExpect(jsonPath("$.evidence[*].sourceType", org.hamcrest.Matchers.not(
            org.hamcrest.Matchers.hasItem("TEMPLATE"))));
  }

  @Test
  @DisplayName("模板与图谱同时命中：答案取图谱关系，模板只作证据（原「谁开设了软件工程」联调问题）")
  void templateDoesNotPreemptGraphAnswer() throws Exception {
    mockMvc.perform(post("/qa/ask").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"question\":\"谁开设了软件工程\",\"requestId\":\"http-template-graph\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SUCCESS"))
        // 直答来自图谱三元组，不再是模板绑定的「软件工程是一门…学科」。
        .andExpect(jsonPath("$.answerMode").value("DIRECT"))
        .andExpect(jsonPath("$.answer").value("计算机学院开设软件工程"))
        // 模板命中不会被丢掉，仍然作为证据返回，可解释性不受影响。
        // 2026-12-08 调整：问题问的是「开设」，模板绑定的是「什么是软件工程」（概念），
        // 属于不同方面，因此模板证据按「答非所问」规则被过滤，只剩图谱事实。
        .andExpect(jsonPath("$.evidence[*].sourceType",
            org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("TEMPLATE"))))
        .andExpect(jsonPath("$.evidence[*].sourceType",
            org.hamcrest.Matchers.hasItem("GRAPH")));
  }

  @Test
  @DisplayName("跨用户声明：请求体 userId 与令牌不一致 → 403")
  void crossUserClaimIsForbidden() throws Exception {
    mockMvc.perform(post("/qa/ask").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"question\":\"计算机由什么组成\",\"userId\":\"" + USER_B + "\"}"))
        .andExpect(status().isForbidden());
  }

  @Test
  @DisplayName("多轮会话全链路：创建 → 追问 → 历史 → 重置 → 再追问")
  void multiTurnSessionFlow() throws Exception {
    MvcResult created = mockMvc.perform(post("/qa/session")
            .header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"HTTP 联调\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andReturn();
    String sessionId = com.jayway.jsonpath.JsonPath.read(
        created.getResponse().getContentAsString(), "$.sessionId");
    createdSessions.add(sessionId);

    // 第一轮
    mockMvc.perform(post("/qa/ask").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"question\":\"计算机由什么组成\",\"requestId\":\"s-1\",\"sessionId\":\""
                + sessionId + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessionId").value(sessionId))
        .andExpect(jsonPath("$.messageId").isNumber())
        .andExpect(jsonPath("$.rewriteApplied").value(false));

    // 第二轮：代词消解
    mockMvc.perform(post("/qa/ask").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"question\":\"它由哪些部分组成\",\"requestId\":\"s-2\",\"sessionId\":\""
                + sessionId + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rewriteApplied").value(true))
        .andExpect(jsonPath("$.resolvedQuestion").value(org.hamcrest.Matchers.containsString("计算机")))
        // 归因问题只命中模板（无 FAQ 精确、无图谱关系）：模板不再抢直答，
        // 因此这是「模板证据 + 生成/降级」的路径，正文仍是知识库原文，可能带降级前缀。
        .andExpect(jsonPath("$.status").value("SUCCESS"))
        .andExpect(jsonPath("$.answer")
            .value(org.hamcrest.Matchers.containsString("计算机由硬件系统和软件系统组成")));

    // 历史
    mockMvc.perform(get("/qa/session/" + sessionId + "/messages")
            .header("Authorization", bearer(USER_A)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(4))
        .andExpect(jsonPath("$[2].originalQuestion").value("它由哪些部分组成"))
        .andExpect(jsonPath("$[3].evidence").isArray());

    // 重置
    mockMvc.perform(post("/qa/session/" + sessionId + "/reset")
            .header("Authorization", bearer(USER_A)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.contextEpoch").value(2));

    // 重置后：不再引用旧上下文
    mockMvc.perform(post("/qa/ask").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"question\":\"它由哪些部分组成\",\"requestId\":\"s-3\",\"sessionId\":\""
                + sessionId + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rewriteApplied").value(false))
        .andExpect(jsonPath("$.status").value("INSUFFICIENT"));

    // 历史仍可查看（重置不删除）
    mockMvc.perform(get("/qa/session/" + sessionId + "/messages")
            .header("Authorization", bearer(USER_A)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(6));
  }

  @Test
  @DisplayName("会话归属：他人访问历史 → 403；不存在的会话 → 404")
  void sessionOwnershipIsEnforced() throws Exception {
    MvcResult created = mockMvc.perform(post("/qa/session")
            .header("Authorization", bearer(USER_A)))
        .andExpect(status().isOk())
        .andReturn();
    String sessionId = com.jayway.jsonpath.JsonPath.read(
        created.getResponse().getContentAsString(), "$.sessionId");
    createdSessions.add(sessionId);

    mockMvc.perform(get("/qa/session/" + sessionId + "/messages")
            .header("Authorization", bearer(USER_B)))
        .andExpect(status().isForbidden());

    mockMvc.perform(get("/qa/session/00000000-0000-0000-0000-000000000000/messages")
            .header("Authorization", bearer(USER_A)))
        .andExpect(status().isNotFound());
  }

  @Test
  @DisplayName("传统问答 /apart：响应格式不变（text/plain 裸字符串）")
  void legacyApartContractUnchanged() throws Exception {
    mockMvc.perform(post("/apart").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"text\":\"张三的职称是什么\"}"))
        .andExpect(status().isOk())
        .andExpect(content().string("张三的职称是教授"));
  }

  @Test
  @DisplayName("非法请求：空问题返回 400，且不写入会话")
  void blankQuestionReturnsBadRequest() throws Exception {
    MvcResult created = mockMvc.perform(post("/qa/session")
            .header("Authorization", bearer(USER_A)))
        .andExpect(status().isOk())
        .andReturn();
    String sessionId = com.jayway.jsonpath.JsonPath.read(
        created.getResponse().getContentAsString(), "$.sessionId");
    createdSessions.add(sessionId);

    mockMvc.perform(post("/qa/ask").header("Authorization", bearer(USER_A))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"question\":\"   \",\"requestId\":\"blank-http\",\"sessionId\":\""
                + sessionId + "\"}"))
        .andExpect(status().isBadRequest());

    Integer count = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM qa_message WHERE session_id = ?", Integer.class, sessionId);
    assertThat(count).isZero();
  }
}
