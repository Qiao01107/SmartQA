package com.example.springboot.controller;

import com.example.springboot.dto.QaMessageView;
import com.example.springboot.dto.QaSessionView;
import com.example.springboot.security.AuthContext;
import com.example.springboot.service.SessionService;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 会话管理入口（M2）。
 *
 * <p>身份只来自 {@link AuthContext}（JWT）：客户端无法通过参数指定「查谁的会话」。
 * 所有路径都登记在 {@code SecurityConfig} 的小程序用户白名单内，未认证一律 401。
 *
 * <p>接口刻意保持窄：只有创建、当前会话、列表、历史、重置、关闭六类操作，
 * 没有「删除会话」——会话与证据是审计数据，不允许通过接口物理删除。
 */
@RestController
public class QaSessionController {

  private final SessionService sessionService;

  public QaSessionController(SessionService sessionService) {
    this.sessionService = sessionService;
  }

  /** 创建会话；可选 body: {"title": "..."}。 */
  @PostMapping("/qa/session")
  public QaSessionView create(@RequestBody(required = false) Map<String, String> body) {
    String userId = AuthContext.identity();
    String title = body == null ? null : body.get("title");
    return sessionService.create(userId, title);
  }

  /** 当前用户最近活跃的会话；没有时返回 204，不隐式创建。 */
  @GetMapping("/qa/session/current")
  public ResponseEntity<QaSessionView> current() {
    QaSessionView view = sessionService.current(AuthContext.identity());
    return view == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(view);
  }

  /** 当前用户的会话列表。 */
  @GetMapping("/qa/session")
  public List<QaSessionView> list(@RequestParam(name = "limit", defaultValue = "20") int limit) {
    return sessionService.list(AuthContext.identity(), limit);
  }

  /** 会话详情（归属校验）。 */
  @GetMapping("/qa/session/{sessionId}")
  public QaSessionView detail(@PathVariable("sessionId") String sessionId) {
    return toView(sessionService.requireOwned(sessionId, AuthContext.identity()));
  }

  /** 历史消息（含证据），重置/关闭后仍可查询。 */
  @GetMapping("/qa/session/{sessionId}/messages")
  public List<QaMessageView> messages(@PathVariable("sessionId") String sessionId,
      @RequestParam(name = "limit", defaultValue = "50") int limit) {
    return sessionService.history(sessionId, AuthContext.identity(), limit);
  }

  /** 重置上下文：历史保留，后续轮次不再引用旧上下文。 */
  @PostMapping("/qa/session/{sessionId}/reset")
  public QaSessionView reset(@PathVariable("sessionId") String sessionId) {
    return sessionService.resetContext(sessionId, AuthContext.identity());
  }

  /** 关闭会话：之后不能再提问，历史仍可查询。 */
  @PostMapping("/qa/session/{sessionId}/close")
  public QaSessionView close(@PathVariable("sessionId") String sessionId) {
    return sessionService.close(sessionId, AuthContext.identity());
  }

  private QaSessionView toView(com.example.springboot.entity.QaSession session) {
    QaSessionView view = new QaSessionView();
    view.setSessionId(session.getSessionId());
    view.setStatus(session.getStatus());
    view.setTitle(session.getTitle());
    view.setTurnCount(session.getTurnCount());
    view.setContextEpoch(session.getContextEpoch());
    view.setCreatedAt(session.getCreatedAt());
    view.setLastActiveAt(session.getLastActiveAt());
    view.setContextResetAt(session.getContextResetAt());
    view.setClosedAt(session.getClosedAt());
    return view;
  }
}
