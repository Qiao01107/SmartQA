package com.example.springboot.controller;

import com.example.springboot.dto.QaRequest;
import com.example.springboot.dto.QaResponse;
import com.example.springboot.dto.QaStatus;
import com.example.springboot.dto.ResultType;
import com.example.springboot.security.AuthContext;
import com.example.springboot.service.ConversationService;
import com.example.springboot.service.GraphEvidenceService;
import com.example.springboot.service.RateLimitService;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 统一问答入口。
 *
 * <p>两条路径映射到<b>同一个</b> {@link ConversationService#ask}，不存在两套问答逻辑：
 * <ul>
 *   <li>{@code POST /qa/ask}：主契约；</li>
 *   <li>{@code POST /qa/llm/ask}：需求文档 T 约定的别名，行为完全一致。</li>
 * </ul>
 *
 * <p>请求带 {@code sessionId} 时走多轮会话（M2）；不带时保持第二阶段单轮行为，
 * 不写任何会话数据，旧客户端零感知。
 *
 * <p>路径不带 {@code /api} 前缀：与现有 79 个端点一致，Web 端由 Vite 代理剥离 {@code /api}，
 * 小程序直连 8081 时也不需要该前缀。
 *
 * <p>身份只来自 {@link AuthContext}：请求体里的 {@code userId} 仅用于一致性校验，
 * 传他人标识直接 403，未认证由安全过滤链返回 401。
 *
 * <p>控制器只做三件事：取可信身份、调用服务、把服务给出的结果码映射为 HTTP 状态；
 * 不写 SQL、不拼装业务事实。
 */
@RestController
public class QaController {

  private static final long RATE_WINDOW_MILLIS = 60_000L;

  /** 示例问题的默认条数与上限：示例只是入口引导，不需要一次给太多。 */
  private static final int DEFAULT_EXAMPLE_COUNT = 4;
  private static final int MAX_EXAMPLE_COUNT = 8;

  private final ConversationService conversationService;
  private final RateLimitService rateLimitService;
  private final GraphEvidenceService graphEvidenceService;

  public QaController(ConversationService conversationService,
      RateLimitService rateLimitService,
      GraphEvidenceService graphEvidenceService) {
    this.conversationService = conversationService;
    this.rateLimitService = rateLimitService;
    this.graphEvidenceService = graphEvidenceService;
  }

  /**
   * 统一问答。
   *
   * @param request 请求体，可为空（空体按参数非法处理，而不是 500）
   * @return 统一响应；HTTP 状态与响应内的 {@code code} 一致
   */
  @PostMapping({"/qa/ask", "/qa/llm/ask"})
  public ResponseEntity<QaResponse> ask(@RequestBody(required = false) QaRequest request) {
    // 未认证 → 401；身份声明与令牌不一致 → 403，均由安全层统一序列化。
    String userId = AuthContext.requireSelf(request == null ? null : request.getUserId());

    // 按可信身份限流：真实模型按 token 计费，必须挡住脚本刷接口。
    String key = "qa:" + userId;
    if (!rateLimitService.allow(key, rateLimitService.getQaPerMinute(), RATE_WINDOW_MILLIS)) {
      long retryAfter = rateLimitService.retryAfterSeconds(key, RATE_WINDOW_MILLIS);
      QaResponse limited = new QaResponse();
      limited.setRequestId(request == null ? null : request.getRequestId());
      limited.setCode(HttpStatus.TOO_MANY_REQUESTS.value());
      limited.setStatus(QaStatus.ERROR);
      limited.setResultType(ResultType.ERROR);
      limited.setErrorCode("RATE_LIMITED");
      limited.setMessage("请求过于频繁，请 " + Math.max(1, retryAfter) + " 秒后再试");
      return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
          .header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, retryAfter)))
          .body(limited);
    }

    QaResponse response = conversationService.ask(request, userId);
    return ResponseEntity.status(response.getCode()).body(response);
  }

  /**
   * 示例问题：按图谱当前内容实时生成，不写死任何演示问题。
   *
   * <p>图谱里登记了哪些实体、哪些关系/属性，这里就返回对应问法；因此示例永远可答，
   * 不会出现「示例能点、系统答不上」的假演示。
   *
   * <p>示例只是入口装饰：图谱不可用时返回空数组，由前端回落，
   * 不能因为示例取不到而让首页报错。
   *
   * @param limit 需要的条数（默认 {@value #DEFAULT_EXAMPLE_COUNT}，上限 {@value #MAX_EXAMPLE_COUNT}）
   */
  @GetMapping("/qa/examples")
  public ResponseEntity<List<String>> examples(
      @RequestParam(value = "limit", required = false) Integer limit) {
    int cap = limit == null
        ? DEFAULT_EXAMPLE_COUNT
        : Math.max(1, Math.min(limit, MAX_EXAMPLE_COUNT));
    try {
      return ResponseEntity.ok(graphEvidenceService.examples(cap));
    } catch (RuntimeException e) {
      return ResponseEntity.ok(List.of());
    }
  }
}
