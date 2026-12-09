package com.example.springboot.service;

import com.example.springboot.entity.WebUsers;
import com.example.springboot.security.PasswordPolicy;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * “忘记密码”验证码流程（服务端校验）。
 *
 * <p>原实现的安全问题：验证码由服务端明文返回给浏览器、再由前端比对，
 * 且重置密码接口 {@code /change_password} 无需登录即可修改任意账号的密码——
 * 等于任何人都能重置管理员密码。此处的改造要点：
 *
 * <ol>
 *   <li>验证码只在服务端生成与保存，<b>绝不出现在任何 HTTP 响应中</b>；</li>
 *   <li>验证码 5 分钟过期、最多尝试 5 次、用后立即作废；</li>
 *   <li>短信通道未配置时<b>不生成验证码</b>，直接返回失败（fail-closed），
 *       不会退化成“无短信也能重置”；</li>
 *   <li>重置成功后吊销该账号此前签发的所有令牌。</li>
 * </ol>
 *
 * <p>验证码保存在进程内存中，单实例部署可用；重启后未使用的验证码失效，属于可接受行为。
 */
@Service
public class PasswordResetService {

  private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

  private static final Duration CODE_TTL = Duration.ofMinutes(5);

  private static final int MAX_ATTEMPTS = 5;

  /** 同一账号两次申请的最小间隔：避免验证码接口被刷、产生真实短信费用。 */
  private static final Duration MIN_SEND_INTERVAL = Duration.ofSeconds(60);

  /** 同一账号的发送统计窗口与次数上限。 */
  private static final Duration SEND_WINDOW = Duration.ofHours(1);

  private static final int MAX_SENDS_PER_WINDOW = 5;

  private static final SecureRandom RANDOM = new SecureRandom();

  private final WebLoginService webLoginService;

  /** 短信通道：生产走榛子云，测试可替换为替身。 */
  private final SmsGateway smsGateway;

  /** account → 验证码记录。 */
  private final Map<String, ResetCode> codes = new ConcurrentHashMap<>();

  /** account → 最近一次签发时间与当小时计数，用于短信发送频率限制。 */
  private final Map<String, SendStat> sendStats = new ConcurrentHashMap<>();

  public PasswordResetService(WebLoginService webLoginService, SmsGateway smsGateway) {
    this.webLoginService = webLoginService;
    this.smsGateway = smsGateway;
  }

  /**
   * 申请重置验证码。
   *
   * @return 统一结构 {@code {success, message}}；不返回验证码本身
   */
  public Map<String, Object> requestCode(String account, String phoneNumber) {
    if (isBlank(account) || isBlank(phoneNumber)) {
      return result(false, "账号和手机号不能为空");
    }
    WebUsers user = webLoginService.findByAccount(account);
    // 账号不存在与手机号不匹配使用同一句提示，避免枚举账号。
    if (user == null || user.getPhone() == null || !user.getPhone().equals(phoneNumber)) {
      return result(false, "账号与手机号不匹配");
    }
    if (!smsGateway.isConfigured()) {
      log.warn("[Reset] 榛子云短信未配置（ZHENZI_SMS_APP_ID/SECRET 为空），"
          + "已拒绝签发验证码，密码重置流程不可用。");
      return result(false, "短信服务未配置，暂时无法通过短信重置密码，请联系超级管理员");
    }
    String rateLimitHint = checkSendRate(account);
    if (rateLimitHint != null) {
      return result(false, rateLimitHint);
    }

    String code = String.format("%06d", RANDOM.nextInt(1_000_000));
    boolean sent = sendSms(phoneNumber, code);
    if (!sent) {
      return result(false, "验证码发送失败，请稍后重试");
    }
    recordSent(account);
    codes.put(account, new ResetCode(code, Instant.now().plus(CODE_TTL)));
    log.info("[Reset] 已为账号 {} 签发重置验证码（有效期 {} 分钟，日志不记录验证码明文）",
        account, CODE_TTL.toMinutes());
    return result(true, "验证码已发送，5 分钟内有效");
  }

  /**
   * 使用验证码重置密码。
   *
   * @return 统一结构 {@code {success, message}}
   */
  public Map<String, Object> resetPassword(String account, String phoneNumber, String code,
      String newPassword) {
    if (isBlank(account) || isBlank(phoneNumber) || isBlank(code)) {
      return result(false, "账号、手机号、验证码均不能为空");
    }
    String policyError = PasswordPolicy.validateAdminPassword(newPassword);
    if (policyError != null) {
      return result(false, policyError);
    }

    ResetCode record = codes.get(account);
    if (record == null || record.isExpired()) {
      codes.remove(account);
      return result(false, "验证码已过期，请重新获取");
    }
    if (record.attempts.incrementAndGet() > MAX_ATTEMPTS) {
      codes.remove(account);
      return result(false, "验证码错误次数过多，请重新获取");
    }
    WebUsers user = webLoginService.findByAccount(account);
    if (user == null || user.getPhone() == null || !user.getPhone().equals(phoneNumber)) {
      return result(false, "账号与手机号不匹配");
    }
    if (!record.code.equals(code.trim())) {
      return result(false, "验证码错误");
    }

    // 一次性使用：校验通过立刻作废，避免重放。
    codes.remove(account);
    boolean changed = webLoginService.changePassword(account, newPassword);
    if (!changed) {
      return result(false, "密码重置失败，请稍后重试");
    }
    log.info("[Reset] 账号 {} 通过短信验证码重置密码成功", account);
    return result(true, "密码重置成功，请使用新密码登录");
  }

  /**
   * 检查发送频率。
   *
   * <p>找回密码接口无需登录，若不限流，攻击者只要知道「账号 + 手机号」就能反复触发
   * 真实短信，既产生费用也构成骚扰。这里按账号做两道限制：60 秒一次、每小时 5 次。
   *
   * @return 命中限制时的提示文案；允许发送返回 {@code null}
   */
  private String checkSendRate(String account) {
    SendStat stat = sendStats.get(account);
    if (stat == null) {
      return null;
    }
    Instant now = Instant.now();
    if (stat.lastSentAt != null) {
      long elapsed = Duration.between(stat.lastSentAt, now).toSeconds();
      if (elapsed < MIN_SEND_INTERVAL.toSeconds()) {
        long wait = MIN_SEND_INTERVAL.toSeconds() - elapsed;
        return String.format("验证码请求过于频繁，请 %d 秒后再试", Math.max(wait, 1));
      }
    }
    if (stat.windowStart == null
        || Duration.between(stat.windowStart, now).compareTo(SEND_WINDOW) >= 0) {
      return null;
    }
    if (stat.sentInWindow >= MAX_SENDS_PER_WINDOW) {
      return "验证码申请次数过多，请 1 小时后再试";
    }
    return null;
  }

  /** 记录一次成功发送，用于下一次频率判定。 */
  private void recordSent(String account) {
    Instant now = Instant.now();
    SendStat stat = sendStats.computeIfAbsent(account, key -> new SendStat());
    if (stat.windowStart == null
        || Duration.between(stat.windowStart, now).compareTo(SEND_WINDOW) >= 0) {
      stat.windowStart = now;
      stat.sentInWindow = 0;
    }
    stat.sentInWindow++;
    stat.lastSentAt = now;
  }

  private boolean sendSms(String phoneNumber, String code) {
    return smsGateway.send(phoneNumber, code);
  }

  private static Map<String, Object> result(boolean success, String message) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("success", success);
    body.put("message", message);
    return body;
  }

  private static boolean isBlank(String value) {
    return value == null || value.trim().isEmpty();
  }

  /** 单个账号的发送频率统计。 */
  private static final class SendStat {

    private Instant lastSentAt;

    private Instant windowStart;

    private int sentInWindow = 0;
  }

  /** 单次验证码记录。 */
  private static final class ResetCode {

    private final String code;

    private final Instant expiresAt;

    private final java.util.concurrent.atomic.AtomicInteger attempts =
        new java.util.concurrent.atomic.AtomicInteger();

    private ResetCode(String code, Instant expiresAt) {
      this.code = code;
      this.expiresAt = expiresAt;
    }

    private boolean isExpired() {
      return Instant.now().isAfter(expiresAt);
    }
  }
}
