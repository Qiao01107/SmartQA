package com.example.springboot.controller;

import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 统一错误响应。
 *
 * <p>此前 {@code /qa/session/**} 的 404/409 返回 Spring 默认结构
 * {@code {timestamp,status,error,path}}，与 {@code QaResponse} 契约不一致；
 * 前端只能靠状态码猜原因。这里统一为：
 * <pre>
 * {
 *   "success": false,
 *   "code": 404,
 *   "status": "ERROR",
 *   "errorCode": "NOT_FOUND",
 *   "message": "会话不存在或已删除",
 *   "path": "/qa/session/xxx",
 *   "timestamp": "2026-12-08T21:30:00+08:00"
 * }
 * </pre>
 *
 * <p>安全约定：未预期的异常（500）只返回固定文案，绝不把 {@code e.getMessage()}
 * 回给客户端——SQL 异常可能带表名、语句片段甚至连接信息。
 */
@RestControllerAdvice
public class ApiExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Map<String, Object>> handleStatus(ResponseStatusException e,
      HttpServletRequest request) {
    HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
    if (status == null) {
      status = HttpStatus.INTERNAL_SERVER_ERROR;
    }
    String message = e.getReason() == null || e.getReason().isBlank()
        ? defaultMessage(status)
        : e.getReason();
    return build(status, errorCode(status), message, request);
  }

  @ExceptionHandler(AccessDeniedException.class)
  public ResponseEntity<Map<String, Object>> handleAccessDenied(AccessDeniedException e,
      HttpServletRequest request) {
    return build(HttpStatus.FORBIDDEN, "FORBIDDEN", "当前账号无权访问该资源", request);
  }

  @ExceptionHandler(AuthenticationCredentialsNotFoundException.class)
  public ResponseEntity<Map<String, Object>> handleUnauthenticated(
      AuthenticationCredentialsNotFoundException e, HttpServletRequest request) {
    return build(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "未认证或凭证已失效", request);
  }

  @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
      MissingServletRequestParameterException.class, IllegalArgumentException.class})
  public ResponseEntity<Map<String, Object>> handleBadRequest(Exception e,
      HttpServletRequest request) {
    return build(HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", "请求参数格式不正确", request);
  }

  @ExceptionHandler(NoResourceFoundException.class)
  public ResponseEntity<Map<String, Object>> handleNotFound(NoResourceFoundException e,
      HttpServletRequest request) {
    return build(HttpStatus.NOT_FOUND, "NOT_FOUND", "请求的资源不存在", request);
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String, Object>> handleUnexpected(Exception e,
      HttpServletRequest request) {
    // 只记录类型与路径，不记录可能含敏感信息的 message。
    log.error("[接口] 未处理异常，path={}，类型={}", request.getRequestURI(),
        e.getClass().getName(), e);
    return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
        "服务暂时不可用，请稍后再试", request);
  }

  private ResponseEntity<Map<String, Object>> build(HttpStatus status, String errorCode,
      String message, HttpServletRequest request) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("success", false);
    body.put("code", status.value());
    body.put("status", "ERROR");
    body.put("errorCode", errorCode);
    body.put("message", message);
    body.put("path", request == null ? null : request.getRequestURI());
    body.put("timestamp", OffsetDateTime.now(ZONE).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
    return ResponseEntity.status(status).body(body);
  }

  private String errorCode(HttpStatus status) {
    return switch (status) {
      case BAD_REQUEST -> "INVALID_ARGUMENT";
      case UNAUTHORIZED -> "UNAUTHORIZED";
      case FORBIDDEN -> "FORBIDDEN";
      case NOT_FOUND -> "NOT_FOUND";
      case CONFLICT -> "CONFLICT";
      case TOO_MANY_REQUESTS -> "RATE_LIMITED";
      default -> status.is4xxClientError() ? "CLIENT_ERROR" : "INTERNAL_ERROR";
    };
  }

  private String defaultMessage(HttpStatus status) {
    return switch (status) {
      case BAD_REQUEST -> "请求参数不正确";
      case UNAUTHORIZED -> "未认证或凭证已失效";
      case FORBIDDEN -> "当前账号无权访问该资源";
      case NOT_FOUND -> "请求的资源不存在";
      case CONFLICT -> "资源状态已变化，请重试";
      case TOO_MANY_REQUESTS -> "请求过于频繁，请稍后再试";
      default -> "服务暂时不可用，请稍后再试";
    };
  }
}
