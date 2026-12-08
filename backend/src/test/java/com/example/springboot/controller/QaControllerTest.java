package com.example.springboot.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.springboot.dto.QaRequest;
import com.example.springboot.dto.QaResponse;
import com.example.springboot.dto.QaStatus;
import com.example.springboot.dto.ResultType;
import com.example.springboot.security.AuthPrincipal;
import com.example.springboot.security.Roles;
import com.example.springboot.service.ConversationService;
import com.example.springboot.service.RateLimitService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;

/**
 * 统一问答入口单测：身份来源、别名映射、状态码映射。
 *
 * <p>重点：身份只能来自认证上下文，请求体里的 userId 只是待校验声明值。
 */
@ExtendWith(MockitoExtension.class)
class QaControllerTest {

  private static final String PHONE = "13800000000";

  @Mock
  private ConversationService conversationService;

  @Mock
  private RateLimitService rateLimitService;

  @InjectMocks
  private QaController qaController;

  @org.junit.jupiter.api.BeforeEach
  void allowRequests() {
    // 单测关注状态码映射，不限流；限流行为由 RateLimitService 自身与集成测试覆盖。
    lenient().when(rateLimitService.getQaPerMinute()).thenReturn(30);
    lenient().when(rateLimitService.allow(anyString(), anyInt(), anyLong())).thenReturn(true);
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private void authenticate(String phone) {
    AuthPrincipal principal = new AuthPrincipal(phone, Roles.WECHAT_USER,
        AuthPrincipal.TYPE_WECHAT, "jti-1", Instant.now(), Instant.now().plusSeconds(600));
    UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
        principal, null, List.of(new SimpleGrantedAuthority(Roles.WECHAT_USER)));
    SecurityContextHolder.getContext().setAuthentication(authentication);
  }

  private static QaResponse successResponse() {
    QaResponse response = new QaResponse();
    response.setCode(200);
    response.setStatus(QaStatus.SUCCESS);
    response.setResultType(ResultType.DIRECT);
    response.setAnswer("计算机由硬件系统和软件系统组成");
    response.setRequestId("req-1");
    return response;
  }

  @Test
  @DisplayName("/qa/ask 与 /qa/llm/ask 映射到同一个方法，不存在两套问答逻辑")
  void bothPathsMapToSameHandler() throws NoSuchMethodException {
    PostMapping mapping = QaController.class.getMethod("ask", QaRequest.class)
        .getAnnotation(PostMapping.class);

    assertThat(mapping).isNotNull();
    assertThat(mapping.value()).containsExactlyInAnyOrder("/qa/ask", "/qa/llm/ask");
  }

  @Test
  @DisplayName("已认证用户提问：返回 200 与统一响应体")
  void returnsOkForAuthenticatedUser() {
    authenticate(PHONE);
    when(conversationService.ask(any(QaRequest.class), eq(PHONE))).thenReturn(successResponse());

    ResponseEntity<QaResponse> entity =
        qaController.ask(new QaRequest("计算机由什么组成", "req-1", false, null));

    assertThat(entity.getStatusCode().value()).isEqualTo(200);
    assertThat(entity.getBody()).isNotNull();
    assertThat(entity.getBody().getStatus()).isEqualTo(QaStatus.SUCCESS);
    assertThat(entity.getBody().getAnswer()).isEqualTo("计算机由硬件系统和软件系统组成");
  }

  @Test
  @DisplayName("超过单用户频率上限：返回 429 + RATE_LIMITED，且不进入业务服务")
  void rejectsWhenRateLimited() {
    authenticate(PHONE);
    when(rateLimitService.allow(eq("qa:" + PHONE), anyInt(), anyLong())).thenReturn(false);
    when(rateLimitService.retryAfterSeconds(anyString(), anyLong())).thenReturn(5L);

    ResponseEntity<QaResponse> entity =
        qaController.ask(new QaRequest("计算机由什么组成", "req-1", false, null));

    assertThat(entity.getStatusCode().value()).isEqualTo(429);
    assertThat(entity.getHeaders().getFirst("Retry-After")).isEqualTo("5");
    assertThat(entity.getBody()).isNotNull();
    assertThat(entity.getBody().getErrorCode()).isEqualTo("RATE_LIMITED");
    verify(conversationService, never()).ask(any(), any());
  }

  @Test
  @DisplayName("未认证访问：拒绝，且不进入业务服务")
  void rejectsUnauthenticated() {
    assertThatThrownBy(() -> qaController.ask(new QaRequest("计算机由什么组成", "req-1", false, null)))
        .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    verify(conversationService, never()).ask(any(), any());
  }

  @Test
  @DisplayName("请求体声明他人 userId：403，且不进入业务服务")
  void rejectsCrossUserClaim() {
    authenticate(PHONE);

    assertThatThrownBy(
        () -> qaController.ask(new QaRequest("计算机由什么组成", "req-1", false, "13900000000")))
        .isInstanceOf(AccessDeniedException.class);
    verify(conversationService, never()).ask(any(), any());
  }

  @Test
  @DisplayName("服务返回 ERROR：HTTP 状态同步为 503，前端不能当成正常答案")
  void mapsErrorCodeToHttpStatus() {
    authenticate(PHONE);
    QaResponse response = new QaResponse();
    response.setCode(503);
    response.setStatus(QaStatus.ERROR);
    response.setResultType(ResultType.ERROR);
    when(conversationService.ask(any(), eq(PHONE))).thenReturn(response);

    ResponseEntity<QaResponse> entity = qaController.ask(null);

    assertThat(entity.getStatusCode().value()).isEqualTo(503);
    assertThat(entity.getBody()).isNotNull();
    assertThat(entity.getBody().getStatus()).isEqualTo(QaStatus.ERROR);
  }

  @Test
  @DisplayName("请求体为空：仍以认证身份调用服务，由服务层返回参数非法，而不是 500")
  void handlesNullRequestBody() {
    authenticate(PHONE);
    QaResponse response = new QaResponse();
    response.setCode(400);
    response.setStatus(QaStatus.ERROR);
    when(conversationService.ask(null, PHONE)).thenReturn(response);

    ResponseEntity<QaResponse> entity = qaController.ask(null);

    assertThat(entity.getStatusCode().value()).isEqualTo(400);
  }
}
