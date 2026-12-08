package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.springboot.dto.QaMessageView;
import com.example.springboot.dto.QaRequest;
import com.example.springboot.dto.QaResponse;
import com.example.springboot.dto.QaStatus;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/**
 * 多轮会话真实 MySQL 集成测试（M2）。
 *
 * <p>为什么必须连真实库：幂等依赖唯一索引、归属依赖真实行、重置依赖 epoch 过滤，
 * 这些都不是 Mock 能证明的。测试使用既有 {@code wechat_users} 中的真实手机号作为身份，
 * 结束后按 sessionId 精确清理本次产生的数据（不触碰其他数据）。
 *
 * <p>覆盖任务书要求的全部验收点：
 * 4 组多轮追问、会话隔离、用户隔离、重置后不引用旧上下文、历史仍可查看、重复请求不重复保存。
 */
@SpringBootTest
class SessionConversationIntegrationTest {

  private static final String USER_A = "13700000099";
  private static final String USER_B = "13800138000";

  @Autowired
  private ConversationService conversationService;

  @Autowired
  private SessionService sessionService;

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

  private String newSession(String owner) {
    String sessionId = sessionService.create(owner, "集成测试会话").getSessionId();
    createdSessions.add(sessionId);
    return sessionId;
  }

  private QaResponse ask(String sessionId, String owner, String requestId, String question) {
    QaRequest request = new QaRequest(question, requestId, false, null);
    request.setSessionId(sessionId);
    return conversationService.ask(request, owner);
  }

  private int messageCount(String sessionId) {
    Integer count = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM qa_message WHERE session_id = ?", Integer.class, sessionId);
    return count == null ? 0 : count;
  }

  @Test
  @DisplayName("4 组多轮追问：每组 2 轮，第二轮必须真正用到上下文")
  void fourFollowUpGroups() {
    // 第 1 组：代词「它」→ 计算机（通用知识问答）
    String s1 = newSession(USER_A);
    QaResponse first = ask(s1, USER_A, "g1-1", "计算机由什么组成");
    assertThat(first.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(first.getAnswer()).contains("硬件系统");
    QaResponse second = ask(s1, USER_A, "g1-2", "它由哪些部分组成");
    assertThat(second.getResolvedQuestion()).contains("计算机").doesNotContain("它");
    assertThat(second.getRewriteApplied()).isTrue();
    assertThat(second.getAnswer()).contains("硬件系统");

    // 第 2 组：代词「它」→ 软件工程
    String s2 = newSession(USER_A);
    assertThat(ask(s2, USER_A, "g2-1", "什么是软件工程").getAnswer()).contains("软件工程");
    QaResponse g2 = ask(s2, USER_A, "g2-2", "它属于哪个学科");
    assertThat(g2.getResolvedQuestion()).contains("软件工程");
    assertThat(g2.getStatus()).isEqualTo(QaStatus.SUCCESS);

    // 第 3 组：代词「它」→ 数据结构
    String s3 = newSession(USER_A);
    assertThat(ask(s3, USER_A, "g3-1", "数据结构有哪些").getAnswer()).contains("数据结构");
    QaResponse g3 = ask(s3, USER_A, "g3-2", "它有哪些类型");
    assertThat(g3.getResolvedQuestion()).contains("数据结构");
    assertThat(g3.getStatus()).isEqualTo(QaStatus.SUCCESS);

    // 第 4 组：自带主题（软件工程）不得被上一轮主题覆盖
    String s4 = newSession(USER_A);
    assertThat(ask(s4, USER_A, "g4-1", "计算机由什么组成").getAnswer()).contains("硬件系统");
    QaResponse g4 = ask(s4, USER_A, "g4-2", "那软件工程呢");
    assertThat(g4.getRewriteApplied()).isFalse();
    assertThat(g4.getResolvedQuestion()).isEqualTo("那软件工程呢");
    assertThat(g4.getAnswer()).contains("软件工程");
  }

  @Test
  @DisplayName("会话隔离：另一个会话的第一轮不会引用本会话上下文")
  void sessionsAreIsolated() {
    String withContext = newSession(USER_A);
    ask(withContext, USER_A, "iso-1", "计算机由什么组成");

    String fresh = newSession(USER_A);
    QaResponse firstTurn = ask(fresh, USER_A, "iso-2", "它由哪些部分组成");

    assertThat(firstTurn.getRewriteApplied()).isFalse();
    assertThat(firstTurn.getStatus()).isEqualTo(QaStatus.INSUFFICIENT);
  }

  @Test
  @DisplayName("用户隔离：他人会话不可读写（403）")
  void usersAreIsolated() {
    String sessionId = newSession(USER_A);

    assertThatThrownBy(() -> sessionService.requireOwned(sessionId, USER_B))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> sessionService.history(sessionId, USER_B, 50))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> sessionService.resetContext(sessionId, USER_B))
        .isInstanceOf(AccessDeniedException.class);
  }

  @Test
  @DisplayName("重置上下文：不再引用旧上下文，但历史仍可查看")
  void resetStopsContextButKeepsHistory() {
    String sessionId = newSession(USER_A);
    ask(sessionId, USER_A, "reset-1", "计算机由什么组成");
    QaResponse before = ask(sessionId, USER_A, "reset-2", "它由哪些部分组成");
    assertThat(before.getResolvedQuestion()).contains("计算机");

    sessionService.resetContext(sessionId, USER_A);

    QaResponse after = ask(sessionId, USER_A, "reset-3", "它由哪些部分组成");
    assertThat(after.getRewriteApplied()).isFalse();
    assertThat(after.getStatus()).isEqualTo(QaStatus.INSUFFICIENT);

    List<QaMessageView> history = sessionService.history(sessionId, USER_A, 50);
    // 重置没有删除历史：2 轮（4 条）+ 重置后 1 轮（2 条）= 6 条。
    assertThat(history).hasSize(6);
    assertThat(history.get(0).getOriginalQuestion()).isEqualTo("计算机由什么组成");
  }

  @Test
  @DisplayName("幂等：同一 requestId 重复提交只保存一轮，且返回首次结果")
  void duplicateRequestIsStoredOnce() {
    String sessionId = newSession(USER_A);

    QaResponse first = ask(sessionId, USER_A, "idem-1", "计算机由什么组成");
    QaResponse second = ask(sessionId, USER_A, "idem-1", "计算机由什么组成");

    assertThat(second.getMessageId()).isEqualTo(first.getMessageId());
    assertThat(second.getMessage()).contains("重复请求");
    assertThat(messageCount(sessionId)).isEqualTo(2);
  }

  @Test
  @DisplayName("历史记录：原问题、改写后问题、证据都可追溯")
  void historyKeepsOriginalResolvedAndEvidence() {
    String sessionId = newSession(USER_A);
    ask(sessionId, USER_A, "hist-1", "计算机由什么组成");
    ask(sessionId, USER_A, "hist-2", "它由哪些部分组成");

    List<QaMessageView> history = sessionService.history(sessionId, USER_A, 50);

    assertThat(history).hasSize(4);
    QaMessageView pronounTurn = history.get(2);
    assertThat(pronounTurn.getRole()).isEqualTo("USER");
    assertThat(pronounTurn.getOriginalQuestion()).isEqualTo("它由哪些部分组成");
    assertThat(pronounTurn.getResolvedQuestion()).contains("计算机");
    assertThat(pronounTurn.isRewriteApplied()).isTrue();

    QaMessageView answer = history.get(3);
    assertThat(answer.getRole()).isEqualTo("ASSISTANT");
    assertThat(answer.getEvidence()).isNotEmpty();
    assertThat(answer.getEvidence().get(0).getSourceId()).isNotBlank();
  }

  @Test
  @DisplayName("空问题不写会话：返回 400，消息数为 0")
  void blankQuestionIsNotRecorded() {
    String sessionId = newSession(USER_A);

    QaResponse response = ask(sessionId, USER_A, "blank-1", "   ");

    assertThat(response.getCode()).isEqualTo(400);
    assertThat(messageCount(sessionId)).isZero();
  }

  @Test
  @DisplayName("关闭会话：后续提问被拒绝，历史仍可查询")
  void closedSessionRejectsNewQuestions() {
    String sessionId = newSession(USER_A);
    ask(sessionId, USER_A, "close-1", "计算机由什么组成");
    sessionService.close(sessionId, USER_A);

    assertThatThrownBy(() -> ask(sessionId, USER_A, "close-2", "计算机由什么组成"))
        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    assertThat(sessionService.history(sessionId, USER_A, 50)).hasSize(2);
  }
}
