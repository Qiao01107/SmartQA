package com.example.springboot.service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 进程内轻量限流与登录失败锁定。
 *
 * <p>为什么需要：{@code /qa/ask} 已接入真实百炼，按 token 计费，脚本刷接口会直接产生费用；
 * 登录接口没有失败计数时，6 位密码可被并发暴力破解（BCrypt 只拖慢单次，不阻止并发）。
 *
 * <p>实现边界：单实例内存计数，不依赖 Redis。多实例部署时每个实例各自计数，
 * 属于「够用且不引入新中间件」的折中；若后续水平扩容，应替换为集中式限流。
 * 计数窗口采用固定窗口（实现简单、可解释），不做令牌桶的平滑突发。
 */
@Service
public class RateLimitService {

  /** 计数超过该规模时顺带清理过期条目，避免长期运行内存膨胀。 */
  private static final int CLEANUP_THRESHOLD = 10_000;

  private final Map<String, Counter> counters = new ConcurrentHashMap<>();
  private final Map<String, Failure> failures = new ConcurrentHashMap<>();

  private final int qaPerMinute;
  private final int loginMaxFailures;
  private final long loginLockMillis;

  public RateLimitService(
      @Value("${smartqa.rate-limit.qa-per-minute:30}") int qaPerMinute,
      @Value("${smartqa.rate-limit.login-max-failures:5}") int loginMaxFailures,
      @Value("${smartqa.rate-limit.login-lock-minutes:15}") long loginLockMinutes) {
    this.qaPerMinute = qaPerMinute <= 0 ? 30 : qaPerMinute;
    this.loginMaxFailures = loginMaxFailures <= 0 ? 5 : loginMaxFailures;
    this.loginLockMillis = Math.max(1L, loginLockMinutes) * 60_000L;
  }

  public int getQaPerMinute() {
    return qaPerMinute;
  }

  /** 固定窗口计数：同一 key 在窗口内最多允许 limit 次。 */
  public boolean allow(String key, int limit, long windowMillis) {
    if (key == null || limit <= 0) {
      return true;
    }
    long now = System.currentTimeMillis();
    cleanupIfNeeded(now);
    Counter counter = counters.computeIfAbsent(key, ignored -> new Counter(now));
    synchronized (counter) {
      if (now - counter.windowStart >= windowMillis) {
        counter.windowStart = now;
        counter.count = 0;
      }
      if (counter.count >= limit) {
        return false;
      }
      counter.count++;
      return true;
    }
  }

  /** 距离窗口重置还有多少秒（用于 Retry-After）。 */
  public long retryAfterSeconds(String key, long windowMillis) {
    Counter counter = counters.get(key);
    if (counter == null) {
      return 0;
    }
    synchronized (counter) {
      long elapsed = System.currentTimeMillis() - counter.windowStart;
      return Math.max(1L, (windowMillis - elapsed) / 1000L);
    }
  }

  /** 登录是否处于锁定期。 */
  public boolean isLoginLocked(String key) {
    Failure failure = failures.get(key);
    return failure != null && failure.lockedUntil > System.currentTimeMillis();
  }

  /** 登录锁剩余秒数。 */
  public long loginLockRemainingSeconds(String key) {
    Failure failure = failures.get(key);
    if (failure == null) {
      return 0;
    }
    long remaining = failure.lockedUntil - System.currentTimeMillis();
    return remaining <= 0 ? 0 : (remaining + 999) / 1000;
  }

  /** 记录一次登录失败；达到阈值后锁定一段时间。 */
  public void onLoginFailure(String key) {
    long now = System.currentTimeMillis();
    Failure failure = failures.computeIfAbsent(key, ignored -> new Failure());
    synchronized (failure) {
      // 距上次失败已超过锁定时长，视为新一轮尝试。
      if (now - failure.lastFailure > loginLockMillis) {
        failure.count = 0;
      }
      failure.lastFailure = now;
      failure.count++;
      if (failure.count >= loginMaxFailures) {
        failure.lockedUntil = now + loginLockMillis;
      }
    }
  }

  /** 登录成功：清除失败计数。 */
  public void onLoginSuccess(String key) {
    failures.remove(key);
  }

  private void cleanupIfNeeded(long now) {
    if (counters.size() < CLEANUP_THRESHOLD) {
      return;
    }
    counters.entrySet().removeIf(entry -> now - entry.getValue().windowStart > 3_600_000L);
    failures.entrySet().removeIf(entry -> now - entry.getValue().lastFailure > 86_400_000L
        && entry.getValue().lockedUntil < now);
  }

  private static final class Counter {
    private long windowStart;
    private int count;

    private Counter(long windowStart) {
      this.windowStart = windowStart;
    }
  }

  private static final class Failure {
    private int count;
    private long lastFailure;
    private long lockedUntil;
  }
}
