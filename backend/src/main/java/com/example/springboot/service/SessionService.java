package com.example.springboot.service;

import com.example.springboot.dao.AnswerEvidenceMapper;
import com.example.springboot.dao.QaMessageMapper;
import com.example.springboot.dao.QaSessionMapper;
import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.QaMessageView;
import com.example.springboot.dto.QaResponse;
import com.example.springboot.dto.QaSessionView;
import com.example.springboot.dto.QaStatus;
import com.example.springboot.dto.ResolvedQuestion;
import com.example.springboot.dto.ResultType;
import com.example.springboot.dto.TurnContext;
import com.example.springboot.entity.AnswerEvidence;
import com.example.springboot.entity.QaMessage;
import com.example.springboot.entity.QaSession;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * 多轮会话服务（M2）。
 *
 * <p><b>身份边界</b>：所有方法都必须传入由 JWT 解析出的 {@code ownerId}，
 * 服务内部再按 {@code owner_id} 校验归属；<b>任何</b>方法都不接受客户端声明的 userId。
 * 访问他人会话抛 {@link AccessDeniedException}（→ 403），会话不存在抛 404。
 *
 * <p><b>历史与重置</b>：{@code resetContext} 只把 {@code context_epoch} +1，
 * <b>不删除</b>任何 {@code qa_message}；历史查询仍然能读到重置前的全部消息，
 * 但上下文解析只取当前代次，因此「重置后不再引用旧上下文」。
 *
 * <p><b>幂等</b>：{@code (session_id, request_id, role)} 唯一索引兜底。
 * 重复请求在 {@link #prepare} 阶段就被识别并直接回放首次结果，
 * 不会再次检索、不会再次调用模型、不会重复写消息。
 *
 * <p><b>与旧 chatting 表的关系</b>：本服务只写 {@code qa_message}，
 * 不写 {@code chatting}，也不做双写；旧表继续由旧链路使用，两者互不重复。
 */
@Service
public class SessionService {

  private static final Logger log = LoggerFactory.getLogger(SessionService.class);

  /** 会话列表默认返回条数。 */
  public static final int DEFAULT_SESSION_LIMIT = 20;

  /** 会话列表最大返回条数（与默认值分离，否则超过 20 条的会话永远不可见）。 */
  public static final int MAX_SESSION_LIMIT = 100;

  /** 新建会话时复用空会话的时间窗（分钟）：仅复用刚创建、尚未提问的会话。 */
  private static final int EMPTY_SESSION_REUSE_MINUTES = 10;

  /** 历史消息默认返回条数。 */
  public static final int DEFAULT_HISTORY_LIMIT = 50;

  /** 历史消息最大返回条数。 */
  public static final int MAX_HISTORY_LIMIT = 200;

  /** 会话标题最大长度。 */
  public static final int MAX_TITLE_LENGTH = 60;

  /** 证据摘要入库长度上限，避免整段知识进库。 */
  private static final int MAX_SNIPPET_LENGTH = 500;

  private final QaSessionMapper sessionMapper;
  private final QaMessageMapper messageMapper;
  private final AnswerEvidenceMapper evidenceMapper;
  private final ContextResolver contextResolver;

  public SessionService(QaSessionMapper sessionMapper, QaMessageMapper messageMapper,
      AnswerEvidenceMapper evidenceMapper, ContextResolver contextResolver) {
    this.sessionMapper = sessionMapper;
    this.messageMapper = messageMapper;
    this.evidenceMapper = evidenceMapper;
    this.contextResolver = contextResolver;
  }

  /**
   * 创建会话。
   *
   * @param ownerId 可信身份（JWT）
   * @param title   可选标题，超长截断
   */
  @Transactional
  public QaSessionView create(String ownerId, String title) {
    requireOwner(ownerId);
    LocalDateTime now = LocalDateTime.now();
    String safeTitle = truncate(title, MAX_TITLE_LENGTH);
    // 反复点「新建会话」不应无限堆积空行：10 分钟内已存在未提问的空会话时直接复用。
    // 只有「无标题」的隐式/首次创建才复用；带标题的创建语义明确，仍新建。
    if (safeTitle == null || safeTitle.isBlank()) {
      QaSession reusable = sessionMapper.findRecentEmptyByOwner(ownerId,
          now.minusMinutes(EMPTY_SESSION_REUSE_MINUTES));
      if (reusable != null) {
        log.info("[会话] 复用最近的空会话，sessionId={}，owner={}", reusable.getSessionId(),
            mask(ownerId));
        return toView(reusable);
      }
    }
    QaSession session = new QaSession();
    session.setSessionId(UUID.randomUUID().toString());
    session.setOwnerId(ownerId);
    session.setStatus(QaSession.STATUS_ACTIVE);
    session.setTitle(safeTitle);
    session.setTurnCount(0);
    session.setContextEpoch(1);
    session.setCreatedAt(now);
    session.setUpdatedAt(now);
    session.setLastActiveAt(now);
    session.setVersion(0);
    sessionMapper.insert(session);
    log.info("[会话] 创建成功，sessionId={}，owner={}", session.getSessionId(), mask(ownerId));
    return toView(session);
  }

  /** 当前用户最近活跃的会话；没有则返回 null（不自动创建，避免隐式写库）。 */
  public QaSessionView current(String ownerId) {
    requireOwner(ownerId);
    QaSession session = sessionMapper.findActiveByOwner(ownerId);
    return session == null ? null : toView(session);
  }

  /** 当前用户的会话列表（最近活跃优先）。 */
  public List<QaSessionView> list(String ownerId, int limit) {
    return list(ownerId, limit, 0);
  }

  /** 当前用户的会话列表（支持 offset 分页）。 */
  public List<QaSessionView> list(String ownerId, int limit, int offset) {
    requireOwner(ownerId);
    int safeLimit = limit <= 0 ? DEFAULT_SESSION_LIMIT
        : Math.min(limit, MAX_SESSION_LIMIT);
    int safeOffset = Math.max(0, offset);
    List<QaSession> sessions = safeOffset == 0
        ? sessionMapper.findByOwner(ownerId, safeLimit)
        : sessionMapper.findByOwnerPage(ownerId, safeLimit, safeOffset);
    return sessions.stream().map(this::toView).toList();
  }

  /** 取会话并校验归属。 */
  public QaSession requireOwned(String sessionId, String ownerId) {
    requireOwner(ownerId);
    if (sessionId == null || sessionId.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "sessionId 不能为空");
    }
    QaSession session = sessionMapper.findBySessionId(sessionId.trim());
    if (session == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在或已删除");
    }
    if (!ownerId.equals(session.getOwnerId())) {
      // 不暴露「会话属于别人」的细节，但明确拒绝。
      throw new AccessDeniedException("禁止访问或修改其他用户的会话");
    }
    return session;
  }

  /**
   * 重置上下文：epoch +1，历史消息保留。
   *
   * <p>重置后本轮及之后的消息写入新代次，上下文解析不再看到旧代次消息。
   */
  @Transactional
  public QaSessionView resetContext(String sessionId, String ownerId) {
    QaSession session = requireOwned(sessionId, ownerId);
    requireActive(session);
    LocalDateTime now = LocalDateTime.now();
    int updated = sessionMapper.resetContext(session.getSessionId(), now, session.getVersion());
    if (updated == 0) {
      // 并发下版本号已变：重读一次再试，仍失败则明确报冲突，不静默吞掉。
      QaSession latest = requireOwned(sessionId, ownerId);
      if (sessionMapper.resetContext(latest.getSessionId(), now, latest.getVersion()) == 0) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "会话状态已变化，请重试");
      }
      latest = requireOwned(sessionId, ownerId);
      return toView(latest);
    }
    log.info("[会话] 上下文已重置（历史保留），sessionId={}，epoch={}", sessionId,
        session.getContextEpoch() + 1);
    return toView(requireOwned(sessionId, ownerId));
  }

  /** 关闭会话：之后不能再提问，但历史仍可查询。 */
  @Transactional
  public QaSessionView close(String sessionId, String ownerId) {
    QaSession session = requireOwned(sessionId, ownerId);
    requireActive(session);
    LocalDateTime now = LocalDateTime.now();
    int updated = sessionMapper.close(session.getSessionId(), now, session.getVersion());
    if (updated == 0) {
      QaSession latest = requireOwned(sessionId, ownerId);
      if (sessionMapper.close(latest.getSessionId(), now, latest.getVersion()) == 0) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "会话状态已变化，请重试");
      }
    }
    log.info("[会话] 已关闭，sessionId={}", sessionId);
    return toView(requireOwned(sessionId, ownerId));
  }

  /**
   * 准备一轮问答：校验归属、检查幂等、裁剪上下文、解析指代。
   *
   * @return 幂等命中时 {@code isDuplicate()=true}，编排层应直接回放
   */
  public TurnContext prepare(String sessionId, String ownerId, String requestId, String question) {
    QaSession session = requireOwned(sessionId, ownerId);
    requireActive(session);

    QaMessage existing = messageMapper.findAssistantByRequest(session.getSessionId(), requestId);
    if (existing != null) {
      log.info("[会话] 幂等命中，sessionId={}，requestId={}，不重复检索/生成", sessionId, requestId);
      return TurnContext.duplicate(session, existing,
          evidenceMapper.findByMessageId(existing.getMessageId()));
    }

    List<QaMessage> recent = messageMapper.findRecent(session.getSessionId(),
        session.getContextEpoch(), ContextResolver.MAX_CONTEXT_MESSAGES);
    List<QaMessage> chronological = new ArrayList<>(recent);
    Collections.reverse(chronological);
    List<QaMessage> history = contextResolver.trim(chronological);
    ResolvedQuestion resolved = contextResolver.resolve(question, history);
    return new TurnContext(session, resolved, history, null, List.of());
  }

  /**
   * 若该 requestId 已经被保存过，则返回首次结果的回放；否则返回 null。
   *
   * <p>用途：并发提交同一 requestId 时，落库阶段可能因唯一索引/行锁竞争失败。
   * 此时不该把异常抛给用户——另一个请求已经把这一轮存下来了，
   * 正确的对外表现是「回放已保存的结果」，而不是 500。
   *
   * @param ownerId 可信身份，内部再次校验归属
   */
  public QaResponse replayIfRecorded(String sessionId, String ownerId, String requestId) {
    if (requestId == null || requestId.isBlank()) {
      return null;
    }
    QaSession session = requireOwned(sessionId, ownerId);
    QaMessage existing = messageMapper.findAssistantByRequest(session.getSessionId(), requestId);
    if (existing == null) {
      return null;
    }
    log.info("[会话] 并发重复提交：回放已保存结果，sessionId={}，requestId={}",
        sessionId, requestId);
    return replay(TurnContext.duplicate(session, existing,
        evidenceMapper.findByMessageId(existing.getMessageId())));
  }

  /** 把首次处理结果还原成响应（幂等回放，证据为入库摘要）。 */
  public QaResponse replay(TurnContext context) {    QaMessage message = context.getDuplicateAssistant();
    QaResponse response = new QaResponse();
    response.setRequestId(message.getRequestId());
    response.setCode(200);
    response.setStatus(parseStatus(message.getStatus()));
    response.setResultType(parseResultType(message.getResultType()));
    response.setAnswer(message.getAnswer());
    response.setAnswerMode(message.getAnswerMode() == null ? null
        : com.example.springboot.dto.AnswerMode.valueOf(message.getAnswerMode()));
    response.setErrorCode(message.getErrorCode());
    response.setModelMode(message.getModelMode());
    response.setEvidence(toEvidence(context.getDuplicateEvidence()));
    response.setSessionId(message.getSessionId());
    response.setMessageId(message.getMessageId());
    response.setResolvedQuestion(message.getResolvedQuestion());
    response.setRewriteApplied(message.isRewriteApplied());
    response.setDegraded(message.isDegraded());
    response.setMessage("重复请求：返回首次处理结果，未重复检索与调用模型（证据为入库摘要）");
    return response;
  }

  /**
   * 保存一轮问答（USER + ASSISTANT + 证据），并刷新会话活跃时间。
   *
   * <p>幂等兜底：并发下同一 requestId 可能同时到达，唯一索引会让后到者插入失败，
   * 此时安静返回（首次结果已经保存），不产生重复消息。
   *
   * @return 保存后的助手消息 ID；因幂等冲突未保存时返回 null
   */
  @Transactional
  public Long record(TurnContext context, String requestId, String question, QaResponse response,
      int latencyMs) {
    QaSession session = context.getSession();
    ResolvedQuestion resolved = context.getResolvedQuestion();
    LocalDateTime now = LocalDateTime.now();
    int turnIndex = session.getTurnCount() + 1;

    QaMessage userMessage = new QaMessage();
    userMessage.setSessionId(session.getSessionId());
    userMessage.setOwnerId(session.getOwnerId());
    userMessage.setRole(QaMessage.ROLE_USER);
    userMessage.setTurnIndex(turnIndex);
    userMessage.setContextEpoch(session.getContextEpoch());
    userMessage.setRequestId(requestId);
    userMessage.setOriginalQuestion(truncate(question, QaService.MAX_QUESTION_LENGTH));
    userMessage.setResolvedQuestion(truncate(resolved.getResolved(), QaService.MAX_QUESTION_LENGTH));
    userMessage.setRewriteApplied(resolved.isApplied());
    userMessage.setRewriteReason(resolved.getReason());
    userMessage.setCreatedAt(now);

    try {
      messageMapper.insert(userMessage);
    } catch (DuplicateKeyException e) {
      log.info("[会话] 并发重复请求被唯一索引拦截，sessionId={}，requestId={}",
          session.getSessionId(), requestId);
      return null;
    }

    QaMessage assistantMessage = new QaMessage();
    assistantMessage.setSessionId(session.getSessionId());
    assistantMessage.setOwnerId(session.getOwnerId());
    assistantMessage.setRole(QaMessage.ROLE_ASSISTANT);
    assistantMessage.setTurnIndex(turnIndex);
    assistantMessage.setContextEpoch(session.getContextEpoch());
    assistantMessage.setRequestId(requestId);
    assistantMessage.setAnswer(response.getAnswer());
    assistantMessage.setAnswerMode(response.getAnswerMode() == null ? null
        : response.getAnswerMode().name());
    assistantMessage.setResultType(response.getResultType() == null ? null
        : response.getResultType().name());
    assistantMessage.setStatus(response.getStatus() == null ? null : response.getStatus().name());
    assistantMessage.setErrorCode(response.getErrorCode());
    assistantMessage.setModelMode(response.getModelMode());
    assistantMessage.setAnswerSourceType(response.getEvidence().isEmpty() ? null
        : response.getEvidence().get(0).getSourceType());
    assistantMessage.setDegraded(response.isDegraded());
    assistantMessage.setLatencyMs(latencyMs);
    assistantMessage.setCreatedAt(now);
    messageMapper.insert(assistantMessage);

    saveEvidence(assistantMessage.getMessageId(), response.getEvidence(), now);
    touch(session);

    if (session.getTitle() == null || session.getTitle().isBlank()) {
      sessionMapper.fillTitleIfEmpty(session.getSessionId(),
          truncate(question, MAX_TITLE_LENGTH));
    }
    response.setSessionId(session.getSessionId());
    response.setMessageId(assistantMessage.getMessageId());
    response.setResolvedQuestion(resolved.getResolved());
    response.setRewriteApplied(resolved.isApplied());
    return assistantMessage.getMessageId();
  }

  /** 历史消息（含证据），按时间正序；归属校验后才会返回。 */
  public List<QaMessageView> history(String sessionId, String ownerId, int limit) {
    return history(sessionId, ownerId, limit, null);
  }

  /**
   * 历史消息（含证据），按时间正序；支持 {@code beforeMessageId} 游标加载更早的消息。
   *
   * <p>查询按 message_id 倒序取「最近 N 条」再反转为正序：长会话中必须保证新消息
   * 一定落在窗口内，否则前端每轮重拉都只能看到最早的 50 条（表现为回答不显示）。
   */
  public List<QaMessageView> history(String sessionId, String ownerId, int limit,
      Long beforeMessageId) {
    QaSession session = requireOwned(sessionId, ownerId);
    int safeLimit = limit <= 0 ? DEFAULT_HISTORY_LIMIT : Math.min(limit, MAX_HISTORY_LIMIT);
    List<QaMessage> page = beforeMessageId == null
        ? messageMapper.findAll(session.getSessionId(), safeLimit)
        : messageMapper.findPage(session.getSessionId(), beforeMessageId, safeLimit);
    List<QaMessage> messages = new ArrayList<>(page == null ? List.of() : page);
    // Mapper 返回倒序（最近优先），对外契约是正序。
    Collections.reverse(messages);

    // 一次取回整页证据，避免每条助手消息一次查询（50 条 → 25 次 → 1 次）。
    Map<Long, List<AnswerEvidence>> evidenceByMessage = loadEvidence(messages);

    List<QaMessageView> views = new ArrayList<>(messages.size());
    for (QaMessage message : messages) {
      QaMessageView view = new QaMessageView();
      view.setMessageId(message.getMessageId());
      view.setRole(message.getRole());
      view.setTurnIndex(message.getTurnIndex());
      view.setOriginalQuestion(message.getOriginalQuestion());
      view.setResolvedQuestion(message.getResolvedQuestion());
      view.setRewriteApplied(message.isRewriteApplied());
      view.setRewriteReason(message.getRewriteReason());
      view.setAnswer(message.getAnswer());
      view.setAnswerMode(message.getAnswerMode());
      view.setResultType(message.getResultType());
      view.setStatus(message.getStatus());
      view.setErrorCode(message.getErrorCode());
      view.setModelMode(message.getModelMode());
      view.setDegraded(message.isDegraded());
      view.setCreatedAt(message.getCreatedAt());
      if (QaMessage.ROLE_ASSISTANT.equals(message.getRole())) {
        view.setEvidence(toEvidence(
            evidenceByMessage.getOrDefault(message.getMessageId(), List.of())));
      }
      views.add(view);
    }
    return views;
  }

  /** 批量取一页消息的证据，按 messageId 分组；没有助手消息时不发查询。 */
  private Map<Long, List<AnswerEvidence>> loadEvidence(List<QaMessage> messages) {
    List<Long> assistantIds = messages.stream()
        .filter(message -> message != null && QaMessage.ROLE_ASSISTANT.equals(message.getRole()))
        .map(QaMessage::getMessageId)
        .filter(java.util.Objects::nonNull)
        .toList();
    if (assistantIds.isEmpty()) {
      return Map.of();
    }
    Map<Long, List<AnswerEvidence>> grouped = new HashMap<>();
    for (AnswerEvidence evidence : evidenceMapper.findByMessageIds(assistantIds)) {
      grouped.computeIfAbsent(evidence.getMessageId(), key -> new ArrayList<>()).add(evidence);
    }
    return grouped;
  }

  private void saveEvidence(Long messageId, List<Evidence> evidence, LocalDateTime now) {
    if (messageId == null || evidence == null || evidence.isEmpty()) {
      return;
    }
    List<AnswerEvidence> items = new ArrayList<>();
    for (Evidence item : evidence) {
      if (item == null) {
        continue;
      }
      AnswerEvidence record = new AnswerEvidence();
      record.setMessageId(messageId);
      record.setEvidenceId(truncate(item.getEvidenceId(), 64));
      record.setSourceType(truncate(item.getSourceType(), 16));
      record.setSourceId(truncate(item.getSourceId(), 200));
      record.setContentSnippet(truncate(item.getContent(), MAX_SNIPPET_LENGTH));
      record.setScore(item.getScore() == null ? null : BigDecimal.valueOf(item.getScore()));
      record.setRetrievalMethod(truncate(item.getRetrievalMethod(), 48));
      record.setSourceSnapshot(truncate(item.getSourceSnapshot(), MAX_SNIPPET_LENGTH));
      record.setCreatedAt(now);
      items.add(record);
    }
    if (!items.isEmpty()) {
      evidenceMapper.insertBatch(items);
    }
  }

  /** 乐观锁刷新会话；失败重读一次，仍失败只告警（不因统计字段失败而丢弃已保存的问答）。 */
  private void touch(QaSession session) {
    LocalDateTime now = LocalDateTime.now();
    if (sessionMapper.touch(session.getSessionId(), now, session.getVersion()) > 0) {
      return;
    }
    QaSession latest = sessionMapper.findBySessionId(session.getSessionId());
    if (latest != null && sessionMapper.touch(latest.getSessionId(), now, latest.getVersion()) > 0) {
      return;
    }
    log.warn("[会话] 活跃时间更新失败（并发冲突），sessionId={}", session.getSessionId());
  }

  private List<Evidence> toEvidence(List<AnswerEvidence> records) {
    List<Evidence> list = new ArrayList<>();
    if (records == null) {
      return list;
    }
    for (AnswerEvidence record : records) {
      Evidence item = new Evidence();
      item.setEvidenceId(record.getEvidenceId());
      item.setSourceType(record.getSourceType());
      item.setSourceId(record.getSourceId());
      item.setContent(record.getContentSnippet());
      item.setScore(record.getScore() == null ? null : record.getScore().doubleValue());
      item.setRetrievalMethod(record.getRetrievalMethod());
      item.setSourceSnapshot(record.getSourceSnapshot());
      list.add(item);
    }
    return list;
  }

  private QaSessionView toView(QaSession session) {
    return QaSessionView.of(session);
  }

  private void requireActive(QaSession session) {
    if (!session.isActive()) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "会话已关闭，请创建新会话");
    }
  }

  private void requireOwner(String ownerId) {
    if (ownerId == null || ownerId.isBlank()) {
      throw new AccessDeniedException("未认证或凭证已失效");
    }
  }

  private QaStatus parseStatus(String value) {
    try {
      return value == null ? QaStatus.ERROR : QaStatus.valueOf(value);
    } catch (IllegalArgumentException e) {
      return QaStatus.ERROR;
    }
  }

  private ResultType parseResultType(String value) {
    try {
      return value == null ? ResultType.ERROR : ResultType.valueOf(value);
    } catch (IllegalArgumentException e) {
      return ResultType.ERROR;
    }
  }

  private String truncate(String text, int max) {
    if (text == null) {
      return null;
    }
    String trimmed = text.trim();
    return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
  }

  /** 日志脱敏：只保留前 3 位与后 2 位。 */
  private String mask(String value) {
    if (value == null || value.length() <= 5) {
      return "***";
    }
    return value.substring(0, 3) + "***" + value.substring(value.length() - 2);
  }
}
