package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.springboot.dao.AnswerEvidenceMapper;
import com.example.springboot.dao.QaMessageMapper;
import com.example.springboot.dao.QaSessionMapper;
import com.example.springboot.dto.AnswerMode;
import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.QaResponse;
import com.example.springboot.dto.QaSessionView;
import com.example.springboot.dto.QaStatus;
import com.example.springboot.dto.ResultType;
import com.example.springboot.dto.TurnContext;
import com.example.springboot.entity.QaMessage;
import com.example.springboot.entity.QaSession;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

/**
 * 会话服务单测（M2）：归属校验、幂等、重置语义、消息与证据落库。
 *
 * <p>Mapper 全部 Mock，不依赖真实数据库；真实库行为由
 * {@code SessionConversationIntegrationTest} 覆盖。
 */
class SessionServiceTest {

  private static final String OWNER = "13700000099";
  private static final String OTHER = "13800138000";
  private static final String SESSION_ID = "11111111-1111-1111-1111-111111111111";

  private QaSessionMapper sessionMapper;
  private QaMessageMapper messageMapper;
  private AnswerEvidenceMapper evidenceMapper;
  private SessionService service;

  @BeforeEach
  void setUp() {
    sessionMapper = mock(QaSessionMapper.class);
    messageMapper = mock(QaMessageMapper.class);
    evidenceMapper = mock(AnswerEvidenceMapper.class);
    service = new SessionService(sessionMapper, messageMapper, evidenceMapper,
        new ContextResolver(new TokenizerService("hanlp-data/fuzzyWords.txt"),
            new QueryNormalizer()));
  }

  private static QaSession session(String owner, String status) {
    QaSession session = new QaSession();
    session.setSessionId(SESSION_ID);
    session.setOwnerId(owner);
    session.setStatus(status);
    session.setTurnCount(0);
    session.setContextEpoch(1);
    session.setCreatedAt(LocalDateTime.now());
    session.setUpdatedAt(LocalDateTime.now());
    session.setLastActiveAt(LocalDateTime.now());
    session.setVersion(0);
    return session;
  }

  @Test
  @DisplayName("创建会话：ID 由服务端生成，所有者来自 JWT")
  void createUsesServerSideIdAndJwtOwner() {
    QaSessionView view = service.create(OWNER, "  测试会话标题  ");

    ArgumentCaptor<QaSession> captor = ArgumentCaptor.forClass(QaSession.class);
    verify(sessionMapper).insert(captor.capture());
    QaSession saved = captor.getValue();
    assertThat(saved.getSessionId()).hasSize(36);
    assertThat(saved.getOwnerId()).isEqualTo(OWNER);
    assertThat(saved.getStatus()).isEqualTo(QaSession.STATUS_ACTIVE);
    assertThat(saved.getTitle()).isEqualTo("测试会话标题");
    assertThat(saved.getContextEpoch()).isEqualTo(1);
    assertThat(view.getSessionId()).isEqualTo(saved.getSessionId());
  }

  @Test
  @DisplayName("归属校验：访问他人会话 → 403")
  void rejectsOtherUsersSession() {
    when(sessionMapper.findBySessionId(SESSION_ID)).thenReturn(session(OTHER, "ACTIVE"));

    assertThatThrownBy(() -> service.requireOwned(SESSION_ID, OWNER))
        .isInstanceOf(AccessDeniedException.class);
  }

  @Test
  @DisplayName("归属校验：会话不存在 → 404")
  void missingSessionIsNotFound() {
    when(sessionMapper.findBySessionId(SESSION_ID)).thenReturn(null);

    assertThatThrownBy(() -> service.requireOwned(SESSION_ID, OWNER))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode().value())
            .isEqualTo(404));
  }

  @Test
  @DisplayName("已关闭会话：拒绝继续提问（409）")
  void closedSessionRejectsPrepare() {
    when(sessionMapper.findBySessionId(SESSION_ID)).thenReturn(session(OWNER, "CLOSED"));

    assertThatThrownBy(() -> service.prepare(SESSION_ID, OWNER, "req-1", "张三的职称是什么"))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode().value())
            .isEqualTo(409));
  }

  @Test
  @DisplayName("幂等：同一 requestId 已有助手消息时直接回放，不再读上下文")
  void duplicateRequestIsReplayedWithoutContext() {
    when(sessionMapper.findBySessionId(SESSION_ID)).thenReturn(session(OWNER, "ACTIVE"));
    QaMessage assistant = new QaMessage();
    assistant.setMessageId(9L);
    assistant.setRole(QaMessage.ROLE_ASSISTANT);
    assistant.setRequestId("req-1");
    assistant.setSessionId(SESSION_ID);
    assistant.setStatus("SUCCESS");
    assistant.setResultType("DIRECT");
    assistant.setAnswerMode("DIRECT");
    assistant.setAnswer("张三的职称是教授");
    assistant.setResolvedQuestion("张三的职称是什么");
    when(messageMapper.findAssistantByRequest(SESSION_ID, "req-1")).thenReturn(assistant);
    when(evidenceMapper.findByMessageId(9L)).thenReturn(List.of());

    TurnContext context = service.prepare(SESSION_ID, OWNER, "req-1", "张三的职称是什么");

    assertThat(context.isDuplicate()).isTrue();
    verify(messageMapper, never()).findRecent(anyString(), anyInt(), anyInt());
    QaResponse replayed = service.replay(context);
    assertThat(replayed.getAnswer()).isEqualTo("张三的职称是教授");
    assertThat(replayed.getMessageId()).isEqualTo(9L);
    assertThat(replayed.getMessage()).contains("重复请求");
  }

  @Test
  @DisplayName("上下文：第二轮代词用上一轮主题解析")
  void prepareResolvesPronounFromHistory() {
    when(sessionMapper.findBySessionId(SESSION_ID)).thenReturn(session(OWNER, "ACTIVE"));
    when(messageMapper.findAssistantByRequest(anyString(), anyString())).thenReturn(null);
    QaMessage previous = new QaMessage();
    previous.setRole(QaMessage.ROLE_USER);
    previous.setOriginalQuestion("张三的职称是什么");
    previous.setResolvedQuestion("张三的职称是什么");
    // findRecent 返回倒序（最近在前）
    when(messageMapper.findRecent(SESSION_ID, 1, ContextResolver.MAX_CONTEXT_MESSAGES))
        .thenReturn(List.of(previous));

    TurnContext context = service.prepare(SESSION_ID, OWNER, "req-2", "他所属什么学院");

    assertThat(context.getResolvedQuestion().isApplied()).isTrue();
    assertThat(context.getResolvedQuestion().getResolved()).contains("张三");
  }

  @Test
  @DisplayName("落库：写入 USER + ASSISTANT + 证据，并回填 messageId")
  void recordWritesMessagesAndEvidence() {
    QaSession session = session(OWNER, "ACTIVE");
    TurnContext context = new TurnContext(session,
        new com.example.springboot.dto.ResolvedQuestion("他是什么职称", "张三是什么职称", true,
            com.example.springboot.dto.ResolvedQuestion.REASON_PRONOUN),
        List.of(), null, List.of());
    QaResponse response = new QaResponse();
    response.setStatus(QaStatus.SUCCESS);
    response.setResultType(ResultType.DIRECT);
    response.setAnswerMode(AnswerMode.DIRECT);
    response.setAnswer("张三的职称是教授");
    Evidence evidence = new Evidence();
    evidence.setEvidenceId("EV-1");
    evidence.setSourceType("GRAPH");
    evidence.setSourceId("bid:1|rel:x|bid:2");
    evidence.setContent("张三的职称是教授");
    response.setEvidence(List.of(evidence));

    // 模拟自增主键回填
    org.mockito.Mockito.doAnswer(invocation -> {
      QaMessage message = invocation.getArgument(0);
      if (QaMessage.ROLE_ASSISTANT.equals(message.getRole())) {
        message.setMessageId(88L);
      }
      return 1;
    }).when(messageMapper).insert(any(QaMessage.class));

    Long messageId = service.record(context, "req-3", "他是什么职称", response, 12);

    assertThat(messageId).isEqualTo(88L);
    assertThat(response.getSessionId()).isEqualTo(SESSION_ID);
    assertThat(response.getMessageId()).isEqualTo(88L);
    assertThat(response.getResolvedQuestion()).isEqualTo("张三是什么职称");

    ArgumentCaptor<QaMessage> messages = ArgumentCaptor.forClass(QaMessage.class);
    verify(messageMapper, org.mockito.Mockito.times(2)).insert(messages.capture());
    QaMessage userMessage = messages.getAllValues().get(0);
    QaMessage assistantMessage = messages.getAllValues().get(1);
    assertThat(userMessage.getRole()).isEqualTo(QaMessage.ROLE_USER);
    assertThat(userMessage.getOriginalQuestion()).isEqualTo("他是什么职称");
    assertThat(userMessage.getResolvedQuestion()).isEqualTo("张三是什么职称");
    assertThat(userMessage.isRewriteApplied()).isTrue();
    assertThat(assistantMessage.getRole()).isEqualTo(QaMessage.ROLE_ASSISTANT);
    assertThat(assistantMessage.getAnswer()).isEqualTo("张三的职称是教授");

    verify(evidenceMapper).insertBatch(any());
    verify(sessionMapper).touch(eq(SESSION_ID), any(LocalDateTime.class), eq(0));
  }

  @Test
  @DisplayName("并发幂等：唯一索引冲突时安静返回，不写助手消息")
  void recordSwallowsDuplicateKey() {
    QaSession session = session(OWNER, "ACTIVE");
    TurnContext context = new TurnContext(session,
        new com.example.springboot.dto.ResolvedQuestion("问题", "问题", false, "NONE"),
        List.of(), null, List.of());
    when(messageMapper.insert(any(QaMessage.class))).thenThrow(new DuplicateKeyException("dup"));

    Long messageId = service.record(context, "req-4", "问题", new QaResponse(), 1);

    assertThat(messageId).isNull();
    verify(messageMapper, org.mockito.Mockito.times(1)).insert(any(QaMessage.class));
  }

  @Test
  @DisplayName("重置上下文：只 +1 代次，不删除任何消息")
  void resetOnlyBumpsEpoch() {
    QaSession session = session(OWNER, "ACTIVE");
    when(sessionMapper.findBySessionId(SESSION_ID)).thenReturn(session);
    when(sessionMapper.resetContext(eq(SESSION_ID), any(LocalDateTime.class), eq(0))).thenReturn(1);

    service.resetContext(SESSION_ID, OWNER);

    verify(sessionMapper).resetContext(eq(SESSION_ID), any(LocalDateTime.class), eq(0));
    // 会话服务没有任何删除消息的入口：重置不得触碰 qa_message。
    verify(messageMapper, never()).insert(any(QaMessage.class));
  }

  @Test
  @DisplayName("历史查询：Mapper 倒序取最近 N 条，对外仍按正序返回")
  void historyReturnsAscendingOrder() {
    when(sessionMapper.findBySessionId(SESSION_ID)).thenReturn(session(OWNER, "ACTIVE"));
    QaMessage later = new QaMessage();
    later.setMessageId(20L);
    later.setRole(QaMessage.ROLE_ASSISTANT);
    later.setAnswer("后一条");
    QaMessage earlier = new QaMessage();
    earlier.setMessageId(10L);
    earlier.setRole(QaMessage.ROLE_USER);
    earlier.setOriginalQuestion("前一条");
    // Mapper 按 message_id DESC 返回（最近优先）。
    when(messageMapper.findAll(SESSION_ID, 50)).thenReturn(List.of(later, earlier));
    when(evidenceMapper.findByMessageIds(List.of(20L))).thenReturn(List.of());

    var views = service.history(SESSION_ID, OWNER, 50);

    assertThat(views).extracting(view -> view.getMessageId()).containsExactly(10L, 20L);
    // 证据必须批量取，不能退化为逐条查询。
    verify(evidenceMapper, never()).findByMessageId(any());
  }

  @Test
  @DisplayName("历史查询：先校验归属，再读消息")
  void historyChecksOwnership() {
    when(sessionMapper.findBySessionId(SESSION_ID)).thenReturn(session(OTHER, "ACTIVE"));

    assertThatThrownBy(() -> service.history(SESSION_ID, OWNER, 50))
        .isInstanceOf(AccessDeniedException.class);
    verify(messageMapper, never()).findAll(anyString(), anyInt());
  }
}
