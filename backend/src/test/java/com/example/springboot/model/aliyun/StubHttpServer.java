package com.example.springboot.model.aliyun;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本地 HTTP 桩服务器（测试专用）。
 *
 * <p>为什么不用 Mockito 直接桩掉 {@code ModelClient}：那样验证的是「编排层拿到某个返回值之后做什么」，
 * 完全没有经过 HTTP——请求有没有真的发出去、header 里带没带 Authorization、JSON 体长什么样、
 * 超时/429/500 是网络层抛出来的还是实现方自己编的，这些全都测不到。
 *
 * <p>本类基于 JDK 自带的 {@code com.sun.net.httpserver}，<b>真实监听 127.0.0.1 端口</b>、
 * 真实收发 HTTP/1.1，不引入任何新依赖。它对被测代码来说就是一台「上游服务器」。
 *
 * <p>能力：
 * <ul>
 *   <li>按脚本返回任意状态码、任意响应体、任意延迟（用于制造读取超时）；</li>
 *   <li>脚本只给一条时可重复使用（用于验证重试次数）；</li>
 *   <li>记录每次请求的方法、路径、Authorization 头、请求体，供断言检查。</li>
 * </ul>
 */
public final class StubHttpServer implements AutoCloseable {

  /** 一次预设响应。 */
  public record Planned(int status, String body, long delayMs) {

    public static Planned of(int status, String body) {
      return new Planned(status, body, 0L);
    }

    public static Planned delayed(int status, String body, long delayMs) {
      return new Planned(status, body, delayMs);
    }
  }

  /** 收到的一次请求（只保留断言需要的字段）。 */
  public record Recorded(String method, String path, String authorization, String body) {
  }

  private final HttpServer server;

  private final Queue<Planned> script = new ConcurrentLinkedQueue<>();

  private final List<Recorded> recorded = Collections.synchronizedList(new ArrayList<>());

  private final AtomicInteger hits = new AtomicInteger();

  private volatile Planned fallback;

  public StubHttpServer() throws IOException {
    this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    this.server.createContext("/", this::handle);
    this.server.setExecutor(null);
    this.server.start();
  }

  /** 追加一条一次性响应。 */
  public StubHttpServer enqueue(Planned planned) {
    script.add(planned);
    return this;
  }

  /** 设置「脚本用完后重复使用的响应」，用于验证重试上限。 */
  public StubHttpServer repeat(Planned planned) {
    this.fallback = planned;
    return this;
  }

  /** 桩服务地址，例如 {@code http://127.0.0.1:52341}。 */
  public String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  /** 已收到的请求总数（等价于「上游被调用了几次」）。 */
  public int hits() {
    return hits.get();
  }

  /** 已收到的请求明细快照。 */
  public List<Recorded> requests() {
    synchronized (recorded) {
      return List.copyOf(recorded);
    }
  }

  public Recorded lastRequest() {
    List<Recorded> all = requests();
    return all.isEmpty() ? null : all.get(all.size() - 1);
  }

  private void handle(HttpExchange exchange) throws IOException {
    hits.incrementAndGet();
    String body = readAll(exchange.getRequestBody());
    recorded.add(new Recorded(
        exchange.getRequestMethod(),
        exchange.getRequestURI().getPath(),
        exchange.getRequestHeaders().getFirst("Authorization"),
        body));

    Planned planned = script.poll();
    if (planned == null) {
      planned = fallback;
    }
    if (planned == null) {
      planned = Planned.of(500, "{\"error\":\"stub 未预设响应\"}");
    }
    if (planned.delayMs() > 0) {
      try {
        Thread.sleep(planned.delayMs());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return;
      }
    }

    byte[] bytes = planned.body() == null ? new byte[0]
        : planned.body().getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
    try {
      if (planned.status() == 204) {
        exchange.sendResponseHeaders(204, -1);
      } else {
        exchange.sendResponseHeaders(planned.status(), bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
          out.write(bytes);
        }
      }
    } catch (IOException ignored) {
      // 客户端已超时断开：桩只需继续服务后续请求，不影响断言。
    } finally {
      exchange.close();
    }
  }

  private static String readAll(InputStream in) throws IOException {
    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
