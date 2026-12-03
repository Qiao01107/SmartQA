package com.example.springboot.service;

import com.example.springboot.dto.AnswerMode;
import com.example.springboot.dto.QaRequest;
import com.example.springboot.dto.QaResponse;
import com.example.springboot.dto.QaStatus;
import com.example.springboot.dto.ResultType;
import com.example.springboot.dto.RetrievalResult;
import com.example.springboot.dto.RetrievalSource;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.stereotype.Service;

/**
 * 统一问答业务编排。
 *
 * <p>职责边界（本阶段）：
 * <ol>
 *   <li>请求校验（空、纯空格、超长）；</li>
 *   <li>可信身份确认（只认调用方传入的、来自认证上下文的身份，请求体里的 userId 仅作一致性校验）；</li>
 *   <li>调用 {@link RetrievalService} 取结构化结果；</li>
 *   <li>整理证据并判定 DIRECT / INSUFFICIENT / ERROR；</li>
 *   <li>产出统一响应。</li>
 * </ol>
 *
 * <p>本阶段<b>不做</b>：会话读取与持久化、模型生成、降级重试。因此 {@code GENERATED} 与
 * {@code FALLBACK} 只保留枚举值，绝不会被写入响应。
 *
 * <p>判定规则（任务书第四节）：
 * <ul>
 *   <li>有可靠标准答案 → SUCCESS + DIRECT；</li>
 *   <li>所有可用来源都成功但无有效答案 → INSUFFICIENT；</li>
 *   <li>有来源失败且没有拿到有效答案 → ERROR（不把故障说成「知识库没答案」）；</li>
 *   <li>部分来源失败但其它来源给出有效答案 → 正常返回，并在 sources 里如实标注失败来源。</li>
 * </ul>
 */
@Service
public class QaService {

  private static final Logger log = LoggerFactory.getLogger(QaService.class);

  /** 问题最大长度：与阶段方案 E1 建议的 500 字一致。 */
  public static final int MAX_QUESTION_LENGTH = 500;

  /** requestId 最大保留长度，防止超长字符串进入响应与日志。 */
  private static final int MAX_REQUEST_ID_LENGTH = 64;

  public static final String ERROR_INVALID_ARGUMENT = "INVALID_ARGUMENT";
  public static final String ERROR_INSUFFICIENT_EVIDENCE = "INSUFFICIENT_EVIDENCE";
  public static final String ERROR_KNOWLEDGE_SOURCE_UNAVAILABLE = "KNOWLEDGE_SOURCE_UNAVAILABLE";
  public static final String ERROR_INTERNAL = "INTERNAL_ERROR";

  private static final String ANSWER_INSUFFICIENT =
      "抱歉，知识库中暂时没有可以支撑该回答的依据，请换一种问法或补充更多信息。";
  private static final String ANSWER_UNAVAILABLE = "抱歉，知识检索服务暂时不可用，请稍后再试。";

  private final RetrievalService retrievalService;

  public QaService(RetrievalService retrievalService) {
    this.retrievalService = retrievalService;
  }

  /**
   * 执行一轮统一问答。
   *
   * @param request             客户端请求，可为 null（视为参数非法）
   * @param authenticatedUserId 由认证上下文取得的可信身份（小程序用户 phone）
   * @return 统一响应；参数非法/证据不足/检索失败都通过响应表达，不抛业务异常
   * @throws AuthenticationCredentialsNotFoundException 未认证（→ 401）
   * @throws AccessDeniedException                      请求体声明的身份与令牌不一致（→ 403）
   */
  public QaResponse ask(QaRequest request, String authenticatedUserId) {
    if (isBlank(authenticatedUserId)) {
      throw new AuthenticationCredentialsNotFoundException("未认证或凭证已失效");
    }
    String requestId = resolveRequestId(request);

    // 身份只来自认证上下文；客户端自声明值仅做一致性校验，绝不用于查询。
    String claimed = request == null ? null : request.getUserId();
    if (!isBlank(claimed) && !claimed.trim().equals(authenticatedUserId)) {
      throw new AccessDeniedException("禁止访问或修改其他用户的数据");
    }

    String question = normalize(request == null ? null : request.getQuestion());
    if (question.isEmpty()) {
      return invalidArgument(requestId, "问题不能为空，请重新输入");
    }
    if (question.length() > MAX_QUESTION_LENGTH) {
      return invalidArgument(requestId,
          "问题长度不能超过 " + MAX_QUESTION_LENGTH + " 个字符，请精简后重试");
    }

    RetrievalResult retrieved;
    try {
      retrieved = retrievalService.retrieve(question);
    } catch (RuntimeException e) {
      // 检索层已对单源异常做了隔离，走到这里说明是编排层的意外异常：
      // 必须明确报错，不能包装成「没有知识」或伪造答案。
      log.error("[问答] 检索编排异常，requestId={}，类型={}", requestId, e.getClass().getSimpleName());
      return unavailable(requestId, ERROR_INTERNAL, "问答处理出现异常，请稍后再试");
    }

    if (retrieved.hasDirectAnswer()) {
      return success(requestId, retrieved);
    }
    if (retrieved.isAnySourceFailed()) {
      return unavailable(requestId, ERROR_KNOWLEDGE_SOURCE_UNAVAILABLE,
          "知识检索服务暂时不可用" + failedSourceHint(retrieved.getSources()),
          retrieved.getSources());
    }
    return insufficient(requestId, retrieved);
  }

  private QaResponse success(String requestId, RetrievalResult retrieved) {
    QaResponse response = base(requestId);
    response.setCode(200);
    response.setStatus(QaStatus.SUCCESS);
    response.setAnswerMode(AnswerMode.DIRECT);
    response.setResultType(ResultType.DIRECT);
    response.setAnswer(retrieved.getDirectAnswer());
    response.setEvidence(retrieved.getEvidence());
    response.setSources(retrieved.getSources());
    response.setMessage(retrieved.isAnySourceFailed()
        ? "已根据可用知识源直接回答；部分来源本轮不可用，详见 sources"
        : "已根据知识库检索结果直接回答");
    return response;
  }

  private QaResponse insufficient(String requestId, RetrievalResult retrieved) {
    QaResponse response = base(requestId);
    response.setCode(200);
    response.setStatus(QaStatus.INSUFFICIENT);
    // 证据不足时不存在回答方式，保持 null，避免前端把 DIRECT 当默认值。
    response.setAnswerMode(null);
    response.setResultType(ResultType.INSUFFICIENT);
    response.setAnswer(ANSWER_INSUFFICIENT);
    response.setEvidence(retrieved.getEvidence());
    response.setSources(retrieved.getSources());
    response.setErrorCode(ERROR_INSUFFICIENT_EVIDENCE);
    response.setMessage("检索源均可用，但没有找到可以支撑该问题的知识");
    return response;
  }

  private QaResponse unavailable(String requestId, String errorCode, String message) {
    return unavailable(requestId, errorCode, message, List.of());
  }

  private QaResponse unavailable(String requestId, String errorCode, String message,
      List<RetrievalSource> sources) {
    QaResponse response = base(requestId);
    response.setCode(503);
    response.setStatus(QaStatus.ERROR);
    response.setAnswerMode(null);
    response.setResultType(ResultType.ERROR);
    response.setAnswer(ANSWER_UNAVAILABLE);
    response.setErrorCode(errorCode);
    response.setMessage(message);
    response.setSources(sources);
    return response;
  }

  private QaResponse invalidArgument(String requestId, String message) {
    QaResponse response = base(requestId);
    response.setCode(400);
    response.setStatus(QaStatus.ERROR);
    response.setAnswerMode(null);
    response.setResultType(ResultType.ERROR);
    // 参数非法不产出任何"答案"，避免客户端把提示语当成知识。
    response.setAnswer(null);
    response.setErrorCode(ERROR_INVALID_ARGUMENT);
    response.setMessage(message);
    return response;
  }

  private QaResponse base(String requestId) {
    QaResponse response = new QaResponse();
    response.setRequestId(requestId);
    return response;
  }

  private String failedSourceHint(List<RetrievalSource> sources) {
    List<String> failed = sources.stream()
        .filter(RetrievalSource::isFailed)
        .map(RetrievalSource::getSourceType)
        .toList();
    return failed.isEmpty() ? "" : "（失败来源：" + String.join("、", failed) + "）";
  }

  private String resolveRequestId(QaRequest request) {
    String raw = request == null ? null : request.getRequestId();
    String trimmed = raw == null ? "" : raw.trim();
    if (trimmed.isEmpty()) {
      return UUID.randomUUID().toString();
    }
    return trimmed.length() > MAX_REQUEST_ID_LENGTH
        ? trimmed.substring(0, MAX_REQUEST_ID_LENGTH)
        : trimmed;
  }

  private String normalize(String question) {
    return question == null ? "" : question.trim();
  }

  private static boolean isBlank(String value) {
    return value == null || value.trim().isEmpty();
  }
}
