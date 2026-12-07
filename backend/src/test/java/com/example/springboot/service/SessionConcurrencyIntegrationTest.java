package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.springboot.dto.QaRequest;
import com.example.springboot.dto.QaResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 会话并发与重复提交的真实环境测试（M9）。
 *
 * <p>为什么必须连真实库：幂等靠的是 {@code qa_message} 上的
 * {@code (session_id, request_id, role)} 唯一索引，以及服务层对
 * {@code DuplicateKeyException} 的处理。Mock 无法证明"数据库真的只接受了一条"。
 *
 * <p>断言的核心不是"两次请求都成功"，而是<b>不产生重复副作用</b>：
 * 同一次提交被并发发送两次时，数据库里只能有 1 条用户消息 + 1 条助手消息。
 */
@SpringBootTest
class SessionConcurrencyIntegrationTest {

  private static final String USER = "13700000099";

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

  private String newSession() {
    String sessionId = sessionService.create(USER, "并发测试会话").getSessionId();
    createdSessions.add(sessionId);
    return sessionId;
  }

  private int count(String sessionId, String role) {
    Integer value = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM qa_message WHERE session_id = ? AND role = ?",
        Integer.class, sessionId, role);
    return value == null ? 0 : value;
  }

  @Test
  @DisplayName("同一 requestId 并发提交两次：库里只有一轮消息，不重复检索/生成")
  void concurrentDuplicateSubmissionProducesOneTurn() throws Exception {
    String sessionId = newSession();
    String requestId = "concurrent-1";
    CountDownLatch startGate = new CountDownLatch(1);
    AtomicInteger completed = new AtomicInteger();

    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<QaResponse> first = pool.submit(() -> submit(sessionId, requestId, startGate, completed));
      Future<QaResponse> second = pool.submit(() -> submit(sessionId, requestId, startGate, completed));
      startGate.countDown();

      QaResponse a = first.get(60, TimeUnit.SECONDS);
      QaResponse b = second.get(60, TimeUnit.SECONDS);

      // 两次请求都应得到可用响应；其中一次可能是"重复请求，回放首次结果"。
      assertThat(a).isNotNull();
      assertThat(b).isNotNull();
    } finally {
      pool.shutdownNow();
    }

    assertThat(completed.get()).isEqualTo(2);
    assertThat(count(sessionId, "USER")).isEqualTo(1);
    assertThat(count(sessionId, "ASSISTANT")).isEqualTo(1);
  }

  private QaResponse submit(String sessionId, String requestId, CountDownLatch gate,
      AtomicInteger completed) throws InterruptedException {
    gate.await(10, TimeUnit.SECONDS);
    QaRequest request = new QaRequest("张三的职称是什么", requestId, false, null);
    request.setSessionId(sessionId);
    try {
      return conversationService.ask(request, USER);
    } finally {
      completed.incrementAndGet();
    }
  }

  @Test
  @DisplayName("重复提交不同 requestId：各自成为独立一轮，互不覆盖")
  void sequentialDifferentRequestIdsAreIndependentTurns() {
    String sessionId = newSession();

    QaRequest first = new QaRequest("张三的职称是什么", "seq-1", false, null);
    first.setSessionId(sessionId);
    QaRequest second = new QaRequest("他属于哪个学院", "seq-2", false, null);
    second.setSessionId(sessionId);

    conversationService.ask(first, USER);
    conversationService.ask(second, USER);

    assertThat(count(sessionId, "USER")).isEqualTo(2);
    assertThat(count(sessionId, "ASSISTANT")).isEqualTo(2);
  }
}
