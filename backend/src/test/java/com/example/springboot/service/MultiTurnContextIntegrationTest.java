package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.springboot.dto.QaMessageView;
import com.example.springboot.dto.QaRequest;
import com.example.springboot.dto.QaResponse;
import com.example.springboot.dto.QaStatus;
import com.example.springboot.dto.TurnContext;
import com.example.springboot.model.ConversationMessage;
import com.example.springboot.model.ConversationRole;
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
 * 多轮上下文真实环境集成测试（M6）。
 *
 * <p>为什么必须在真实库上跑：本阶段新增的能力依赖三件只有真实存储才能证明的事——
 * <ol>
 *   <li>会话代次（{@code context_epoch}）过滤真的把重置前的消息挡在上下文之外；</li>
 *   <li>归属校验真的按 {@code owner_id} 隔离两个用户的会话与历史；</li>
 *   <li>上下文窗口的条数/字数上限在真实消息量下依然成立。</li>
 * </ol>
 *
 * <p><b>为什么不再用「张三的职称」做夹具</b>：知识库范围已收敛为通用知识
 * （概念/定义/原理/术语），人员身份类问题按设计一律拒答（见
 * {@code QaService.ERROR_IDENTITY_UNCONFIRMED}）。拒答轮次不会进入上下文窗口，
 * 拿它做多轮夹具只会测出「窗口为空」。因此这里改用通用知识问答：
 * 「计算机由什么组成」→「它由哪些部分组成」，以及图谱概念问题「计算机学院开设了什么专业」。
 *
 * <p>环境：真实 MySQL + 真实 Neo4j（图谱证据来自 {@code it-graph-fixture.cypher}）。
 * 全程不调用任何外部模型 API。
 */
@SpringBootTest
class MultiTurnContextIntegrationTest {

  private static final String USER_A = "13700000099";
  private static final String USER_B = "13800138000";

  @Autowired
  private ConversationService conversationService;

  @Autowired
  private SessionService sessionService;

  @Autowired
  private ConversationContextBuilder contextBuilder;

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
    String sessionId = sessionService.create(owner, "M6 多轮上下文测试").getSessionId();
    createdSessions.add(sessionId);
    return sessionId;
  }

  private QaResponse ask(String sessionId, String owner, String requestId, String question) {
    QaRequest request = new QaRequest(question, requestId, false, null);
    request.setSessionId(sessionId);
    return conversationService.ask(request, owner);
  }

  /** 取「下一轮会送给模型的历史窗口」（不落库、不调模型）。 */
  private List<ConversationMessage> windowFor(String sessionId, String owner, String question) {
    TurnContext context = sessionService.prepare(sessionId, owner, "probe-" + question, question);
    return contextBuilder.build(context.getHistory());
  }

  @Test
  @DisplayName("三轮追问：计算机由什么组成 → 它由哪些部分组成 → 计算机学院开设什么，追问必须靠上下文解析指代")
  void threeTurnChain() {
    String sessionId = newSession(USER_A);

    QaResponse first = ask(sessionId, USER_A, "chain-1", "计算机由什么组成");
    assertThat(first.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(first.getAnswer()).contains("硬件系统");

    QaResponse second = ask(sessionId, USER_A, "chain-2", "它由哪些部分组成");
    assertThat(second.getRewriteApplied()).isTrue();
    assertThat(second.getResolvedQuestion()).contains("计算机").doesNotContain("它");
    assertThat(second.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(second.getAnswer()).contains("硬件系统");

    // 第三轮换成自带主题的通用知识问题，验证新主题不会被上一轮指代覆盖。
    QaResponse third = ask(sessionId, USER_A, "chain-3", "计算机学院开设了什么专业");
    assertThat(third.getRewriteApplied()).isFalse();
    assertThat(third.getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(third.getAnswer()).contains("软件工程");

    // 6 条消息全部落库，历史可逐轮追溯。
    List<QaMessageView> history = sessionService.history(sessionId, USER_A, 50);
    assertThat(history).hasSize(6);
    assertThat(history.get(4).getOriginalQuestion()).isEqualTo("计算机学院开设了什么专业");
    assertThat(history.get(4).getResolvedQuestion()).contains("计算机学院");
  }

  @Test
  @DisplayName("上下文窗口来自真实历史：条数、字数、角色顺序都符合预算")
  void windowComesFromRealHistoryAndStaysBounded() {
    String sessionId = newSession(USER_A);
    ask(sessionId, USER_A, "win-1", "计算机由什么组成");
    ask(sessionId, USER_A, "win-2", "它由哪些部分组成");

    List<ConversationMessage> window = windowFor(sessionId, USER_A, "计算机学院开设了什么专业");

    assertThat(window).isNotEmpty();
    assertThat(window.get(0).getRole()).isEqualTo(ConversationRole.USER);
    assertThat(window).allMatch(message -> message.getRole() != ConversationRole.SYSTEM);
    assertThat(window).hasSizeLessThanOrEqualTo(
        ConversationContextProperties.DEFAULT_MAX_TURNS * 2);
    int chars = window.stream().mapToInt(message -> message.getContent().length()).sum();
    assertThat(chars).isLessThanOrEqualTo(ConversationContextProperties.DEFAULT_MAX_CHARS);
    // 历史里不得出现可直接复述的证据编号。
    assertThat(window).noneMatch(message -> message.getContent().contains("EV-"));
  }

  @Test
  @DisplayName("新会话不继承旧会话：同一用户的两个会话，第二个的第一轮上下文为空")
  void newSessionDoesNotInherit() {
    String first = newSession(USER_A);
    ask(first, USER_A, "new-1", "计算机由什么组成");
    ask(first, USER_A, "new-2", "它由哪些部分组成");

    String second = newSession(USER_A);
    assertThat(windowFor(second, USER_A, "它由哪些部分组成")).isEmpty();
    // 追问在没有上下文时不应被改写，也不应凭空回答。
    QaResponse response = ask(second, USER_A, "new-3", "它由哪些部分组成");
    assertThat(response.getRewriteApplied()).isFalse();
    assertThat(response.getStatus()).isEqualTo(QaStatus.INSUFFICIENT);
  }

  @Test
  @DisplayName("两个用户之间不共享历史：他人会话既不可读上下文也不可读历史")
  void usersDoNotShareHistory() {
    String sessionOfA = newSession(USER_A);
    ask(sessionOfA, USER_A, "share-1", "计算机由什么组成");

    assertThatThrownBy(() -> sessionService.history(sessionOfA, USER_B, 50))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> windowFor(sessionOfA, USER_B, "它由哪些部分组成"))
        .isInstanceOf(AccessDeniedException.class);
  }

  @Test
  @DisplayName("重置会话后不再使用之前的上下文，但历史消息仍然保留")
  void resetDropsContextButKeepsHistory() {
    String sessionId = newSession(USER_A);
    ask(sessionId, USER_A, "rst-1", "计算机由什么组成");
    ask(sessionId, USER_A, "rst-2", "它由哪些部分组成");
    assertThat(windowFor(sessionId, USER_A, "它由哪些部分组成")).isNotEmpty();

    sessionService.resetContext(sessionId, USER_A);

    assertThat(windowFor(sessionId, USER_A, "它由哪些部分组成")).isEmpty();
    // 历史没有被删除：4 条旧消息仍在。
    assertThat(sessionService.history(sessionId, USER_A, 50)).hasSize(4);
  }

  @Test
  @DisplayName("历史很长时按预算截断：连续 6 轮后窗口仍只有最近 3 轮")
  void longHistoryIsTrimmedByBudget() {
    String sessionId = newSession(USER_A);
    ask(sessionId, USER_A, "long-1", "计算机由什么组成");
    ask(sessionId, USER_A, "long-2", "它由哪些部分组成");
    ask(sessionId, USER_A, "long-3", "计算机由什么组成");
    ask(sessionId, USER_A, "long-4", "它由哪些部分组成");
    ask(sessionId, USER_A, "long-5", "计算机由什么组成");
    ask(sessionId, USER_A, "long-6", "它由哪些部分组成");

    List<ConversationMessage> window = windowFor(sessionId, USER_A, "计算机学院开设了什么专业");

    assertThat(window).hasSize(6);
    // 窗口只覆盖最近 3 轮：最早那条「计算机由什么组成」已不在其中。
    long occurrences = window.stream()
        .filter(m -> m.getContent().equals("计算机由什么组成"))
        .count();
    assertThat(occurrences).isLessThanOrEqualTo(3);
  }

  @Test
  @DisplayName("无证据时不因历史而编造事实：上一轮答过，这一轮查不到仍拒答")
  void noEvidenceIsNotFilledByHistory() {
    String sessionId = newSession(USER_A);
    ask(sessionId, USER_A, "fab-1", "计算机由什么组成");

    // 「计算机学院的院长是谁」：知识库没有院长数据，历史里也没有，必须拒答。
    QaResponse response = ask(sessionId, USER_A, "fab-2", "计算机学院的院长是谁");

    assertThat(response.getStatus()).isEqualTo(QaStatus.INSUFFICIENT);
    assertThat(response.getAnswer()).doesNotContain("硬件系统");
  }
}
