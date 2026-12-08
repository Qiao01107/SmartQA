package com.example.springboot.service;

import com.example.springboot.dto.QaRequest;
import com.example.springboot.dto.QaResponse;
import com.example.springboot.dto.TurnContext;
import com.example.springboot.model.ConversationMessage;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * 会话编排层（M2）：把「单轮问答」与「多轮会话」组合起来。
 *
 * <p>为什么单独一层而不是把会话塞进 {@link QaService}：
 * <ul>
 *   <li>{@link QaService} 的职责是「一轮问题 → 一轮答案」，第二阶段的单轮契约与测试全部依赖它；</li>
 *   <li>会话涉及归属校验、幂等、历史读取、消息落库，属于另一组关注点；</li>
 *   <li>分开后，{@code /qa/ask} 不带 sessionId 时<b>行为与第二阶段完全一致</b>，不引入任何隐式写库。</li>
 * </ul>
 *
 * <p>流程（带 sessionId）：
 * <ol>
 *   <li>校验归属与状态（他人会话 403、不存在 404、已关闭 409）；</li>
 *   <li>幂等检查：同一 requestId 已处理过 → 直接回放首次结果，不检索、不调模型；</li>
 *   <li>读取上下文并做指代消解，得到本轮实际检索用的问题；</li>
 *   <li>把裁剪后的历史窗口一并交给单轮 {@link QaService#ask}（M6：模型可见结构化历史）；</li>
 *   <li>保存 USER（原问题 + 改写后问题）与 ASSISTANT（回答 + 证据）。</li>
 * </ol>
 *
 * <p><b>历史与证据的边界（M6）</b>：历史只影响「模型如何理解问题」，不影响「能不能回答」。
 * 检索与证据门禁仍然只看本轮改写后的问题，因此「上一轮答过、这一轮查不到」时依旧走拒答，
 * 不会因为历史里出现过就当作事实。
 */
@Service
public class ConversationService {

  private static final Logger log = LoggerFactory.getLogger(ConversationService.class);

  private static final int MAX_REQUEST_ID_LENGTH = 64;

  /** 落库并发冲突时的最多尝试次数（含首次）。 */
  private static final int PERSIST_ATTEMPTS = 2;

  private final QaService qaService;
  private final SessionService sessionService;
  private final ConversationContextBuilder contextBuilder;

  public ConversationService(QaService qaService, SessionService sessionService,
      ConversationContextBuilder contextBuilder) {
    this.qaService = qaService;
    this.sessionService = sessionService;
    this.contextBuilder = contextBuilder;
  }

  /**
   * 执行一次问答（有 sessionId 时走多轮，无 sessionId 时保持单轮）。
   *
   * @param request 客户端请求，可为 null
   * @param userId  由 JWT 解析出的可信身份
   */
  public QaResponse ask(QaRequest request, String userId) {
    String sessionId = request == null ? null : trim(request.getSessionId());
    if (sessionId == null) {
      // 无会话：完全沿用第二阶段单轮行为，不写任何会话数据。
      return qaService.ask(request, userId);
    }

    String question = request.getQuestion() == null ? "" : request.getQuestion().trim();
    // 空问题/超长问题不进入会话，避免把无效请求记成一轮对话。
    if (question.isEmpty() || question.length() > QaService.MAX_QUESTION_LENGTH) {
      QaResponse invalid = qaService.ask(request, userId);
      invalid.setSessionId(sessionId);
      return invalid;
    }

    String requestId = ensureRequestId(request);
    TurnContext context = sessionService.prepare(sessionId, userId, requestId, question);
    if (context.isDuplicate()) {
      return sessionService.replay(context);
    }

    long startedAt = System.nanoTime();
    QaRequest effective = new QaRequest(context.getResolvedQuestion().getResolved(), requestId,
        request.getIsVoice(), request.getUserId());
    effective.setSessionId(sessionId);

    // 历史窗口在这里构建而不是在 QaService 内部：会话相关的一切（归属、代次、裁剪）
    // 都留在会话层，QaService 只接收「已经安全的、结构化的」历史。
    List<ConversationMessage> history = contextBuilder.build(context.getHistory());

    QaResponse response = qaService.ask(effective, userId, history);
    int latencyMs = (int) Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);

    QaResponse persisted = persist(sessionId, userId, requestId, question, context, response,
        latencyMs);
    if (persisted != null) {
      // 并发重复提交由另一个请求先落库：对外回放那份结果，保持「一次提交一份答案」。
      return persisted;
    }
    log.info("[会话] 本轮完成，sessionId={}，requestId={}，改写={}，历史 {} 条，状态={}，耗时={}ms",
        sessionId, requestId, context.getResolvedQuestion().isApplied(), history.size(),
        response.getStatus(), latencyMs);
    return response;
  }

  /**
   * 落库，并在并发竞争（死锁 / 唯一索引冲突）时退化为「回放已保存结果」。
   *
   * <p>为什么需要这段：两个请求带同一 {@code requestId} 同时到达时，
   * 唯一索引只能保证「不会写出两轮」，却会让后到的那个事务在
   * 「消息插入」与「会话活跃时间更新」之间形成锁等待甚至死锁（MySQL 1213）。
   * 这不是用户错误，也不该变成 500——正确语义是：另一次提交已经成功，直接回放它。
   *
   * <p>重试上限为 2 次且不 sleep：死锁在对方事务提交后立即解除，
   * 盲目退避只会拉长响应时间。
   *
   * @return 需要回放的响应；正常落库（或本轮本就重复）时返回 null
   */
  private QaResponse persist(String sessionId, String userId, String requestId, String question,
      TurnContext context, QaResponse response, int latencyMs) {
    for (int attempt = 1; attempt <= PERSIST_ATTEMPTS; attempt++) {
      try {
        Long messageId = sessionService.record(context, requestId, question, response, latencyMs);
        if (messageId == null) {
          // 唯一索引冲突：另一个并发请求已经保存了这一轮，回放它的结果，
          // 不能把「未保存」当成「保存成功」继续返回（否则用户看到的回答没有历史）。
          QaResponse recorded = sessionService.replayIfRecorded(sessionId, userId, requestId);
          if (recorded != null) {
            return recorded;
          }
          log.error("[会话] 本轮未能落库且无既有结果可回放，sessionId={}，requestId={}",
              sessionId, requestId);
          response.setMessage((response.getMessage() == null ? "" : response.getMessage()
              + "；") + "本轮回答未能写入会话历史，可重试同一 requestId 以获得一致结果");
          return null;
        }
        return null;
      } catch (DataAccessException e) {
        // 唯一索引 / 行锁竞争：先看是否已经有落库结果。
        QaResponse recorded = sessionService.replayIfRecorded(sessionId, userId, requestId);
        if (recorded != null) {
          return recorded;
        }
        log.warn("[会话] 落库并发冲突，第 {} 次，sessionId={}，requestId={}，类型={}",
            attempt, sessionId, requestId, e.getClass().getSimpleName());
        if (attempt == PERSIST_ATTEMPTS) {
          // 仍然失败：如实告知本轮结果未入库，不伪装成已保存。
          log.error("[会话] 落库最终失败，本轮回答未写入历史，sessionId={}，requestId={}",
              sessionId, requestId);
          response.setMessage((response.getMessage() == null ? "" : response.getMessage()
              + "；") + "本轮回答未能写入会话历史，可重试同一 requestId 以获得一致结果");
        }
      }
    }
    return null;
  }

  /** requestId 为空时由服务端生成，并回写到请求对象，保证「响应 / 幂等键 / 消息记录」三者一致。 */
  private String ensureRequestId(QaRequest request) {
    String raw = request.getRequestId();
    String trimmed = raw == null ? "" : raw.trim();
    String requestId = trimmed.isEmpty() ? UUID.randomUUID().toString() : trimmed;
    if (requestId.length() > MAX_REQUEST_ID_LENGTH) {
      requestId = requestId.substring(0, MAX_REQUEST_ID_LENGTH);
    }
    request.setRequestId(requestId);
    return requestId;
  }

  private String trim(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
