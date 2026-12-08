package com.example.springboot.model.aliyun;

import com.example.springboot.model.ModelClient;
import com.example.springboot.model.ModelErrorType;
import com.example.springboot.model.ModelMode;
import com.example.springboot.model.ModelRequest;
import com.example.springboot.model.ModelResult;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.TimeUnit;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 阿里云百炼（DashScope）模型适配器 —— <b>真实供应商实现</b>。
 *
 * <p>定位：它只是 {@link ModelClient} 的又一个实现，被装配进原有编排链路后，
 * {@code QaService} 的检索、证据门禁（{@code EvidenceGateService}）、生成校验
 * （{@code GeneratedAnswerValidator}）、降级与审计<b>全部沿用原样</b>，本类不参与其中任何一环。
 *
 * <p>安全与合规约束（逐条对应任务书要求）：
 * <ol>
 *   <li><b>凭据只从环境变量来</b>：{@code LLM_API_KEY} → {@code ModelProperties.apiKey}，
 *       本类不读数据库、不读文件、不接受请求参数传入的 key；</li>
 *   <li><b>模型名与地址外置</b>：{@code LLM_MODEL} / {@code LLM_BASE_URL}，代码中不出现任何产品名或地址常量；</li>
 *   <li><b>超时沿用既有配置</b>：连接超时用 {@code llm.connect-timeout-ms}，读取与单次调用上限用
 *       {@code llm.read-timeout-ms} / 本轮预算 {@code ModelRequest.timeoutMs}；</li>
 *   <li><b>不吞异常、不伪装成功</b>：任何失败都返回 {@code success=false} 并给出既有错误分类；</li>
 *   <li><b>不绕过门禁与校验</b>：本类不做权限判断、不做引用合法性过滤、不自行裁剪回答；</li>
 *   <li><b>不把真实调用标成 Mock，也不把 Mock 标成 REAL</b>：本类产出的结果恒为
 *       {@link ModelMode#REAL}，且只有在拿到 HTTP 200 且结构可解析时才是 {@code success=true}；</li>
 *   <li><b>不泄露密钥</b>：所有对外字符串都过 {@link AliyunRedaction}，
 *       {@link #toString()} 只输出「是否已配置」。</li>
 * </ol>
 *
 * <p><b>诚实边界</b>：本类只经过<b>本地 HTTP 桩</b>验证（真实建立 TCP 连接、真实收发 HTTP），
 * 不代表已与阿里云生产接口联调成功。真实调用需要用户在本机配置 endpoint / model / key 后执行，
 * 见 {@code docs/development/STAGE_M5_FINAL_TEST_REPORT.md} 的 BLOCKED 项。
 */
public class AliyunDashScopeModelClient implements ModelClient {

  private static final Logger log = LoggerFactory.getLogger(AliyunDashScopeModelClient.class);

  /** 审计与日志中使用的提供方标识。 */
  public static final String PROVIDER = "aliyun-dashscope";

  /** OpenAI 兼容协议的固定路径后缀。 */
  public static final String CHAT_COMPLETIONS_PATH = "chat/completions";

  /** 响应体大小上限：超过即判为异常结构，避免被超大响应拖垮内存。 */
  public static final int MAX_RESPONSE_CHARS = 1_000_000;

  /** 错误摘要中允许保留的上游正文长度。 */
  private static final int MAX_DETAIL_CHARS = 160;

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  private final OkHttpClient httpClient;

  private final HttpUrl endpoint;

  private final String model;

  private final String apiKey;

  private final AliyunProtocol protocol;

  private final int defaultTimeoutMs;

  /**
   * 构造适配器。
   *
   * @param baseUrl          OpenAI 兼容模式的服务地址，如 {@code https://<host>/compatible-mode/v1}
   * @param model            模型名称，来自环境变量
   * @param apiKey           凭据，来自环境变量
   * @param protocol         协议（只接受已实现的协议）
   * @param connectTimeoutMs 连接超时（毫秒）
   * @param readTimeoutMs    读取超时（毫秒），同时作为单次调用缺省上限
   * @throws IllegalArgumentException 配置不完整、协议未实现或地址非法时抛出（装配层应转成 Disabled）
   */
  public AliyunDashScopeModelClient(String baseUrl, String model, String apiKey,
      AliyunProtocol protocol, int connectTimeoutMs, int readTimeoutMs) {
    if (protocol == null || !protocol.isImplemented()) {
      throw new IllegalArgumentException("阿里云适配器协议不可用："
          + (protocol == null ? "<null>" : protocol.configValue())
          + "，当前已实现：" + AliyunProtocol.implementedValues());
    }
    if (isBlank(baseUrl)) {
      throw new IllegalArgumentException("缺少服务地址（LLM_BASE_URL）");
    }
    if (isBlank(model)) {
      throw new IllegalArgumentException("缺少模型名称（LLM_MODEL）");
    }
    if (isBlank(apiKey)) {
      throw new IllegalArgumentException("缺少凭据（LLM_API_KEY）");
    }
    this.endpoint = resolveEndpoint(baseUrl);
    this.model = model.trim();
    this.apiKey = apiKey.trim();
    this.protocol = protocol;
    this.defaultTimeoutMs = Math.max(1000, readTimeoutMs);
    this.httpClient = new OkHttpClient.Builder()
        .connectTimeout(Math.max(500, connectTimeoutMs), TimeUnit.MILLISECONDS)
        .readTimeout(this.defaultTimeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(this.defaultTimeoutMs, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false) // 重试统一由 ReliabilityService 负责，避免双层重试放大请求量
        .build();
  }

  /**
   * 由服务地址推导请求 URL。
   *
   * <p>兼容三种常见写法，避免把「路径怎么写」变成隐性协议约定：
   * <ul>
   *   <li>已带完整路径（以 {@code /chat/completions} 结尾）→ 原样使用；</li>
   *   <li>以 {@code /} 结尾或没有版本段 → 追加 {@code /chat/completions}；</li>
   *   <li>其它（如 {@code .../compatible-mode/v1}）→ 追加 {@code /chat/completions}。</li>
   * </ul>
   */
  public static HttpUrl resolveEndpoint(String baseUrl) {
    String trimmed = baseUrl == null ? "" : baseUrl.trim();
    if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
      throw new IllegalArgumentException("服务地址必须以 http:// 或 https:// 开头");
    }
    while (trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    String url = trimmed.endsWith(CHAT_COMPLETIONS_PATH)
        ? trimmed
        : trimmed + "/" + CHAT_COMPLETIONS_PATH;
    HttpUrl parsed = HttpUrl.parse(url);
    if (parsed == null) {
      throw new IllegalArgumentException("服务地址格式非法");
    }
    return parsed;
  }

  @Override
  public ModelResult generate(ModelRequest request) {
    long startedAt = System.nanoTime();
    if (request == null || request.getEvidence().isEmpty()) {
      // 与 Mock 保持同一条语义：没有证据就不该调用模型（这是设计约束，不是故障）。
      return ModelResult.failure(ModelMode.REAL, ModelErrorType.NO_EVIDENCE,
          "请求中没有可用证据，拒绝调用真实模型", elapsed(startedAt), null);
    }

    String payload = AliyunChatRequest.toJson(request, model);
    long budgetMs = request.getTimeoutMs() > 0 ? request.getTimeoutMs() : defaultTimeoutMs;

    Request httpRequest = new Request.Builder()
        .url(endpoint)
        .post(okhttp3.RequestBody.create(payload, JSON))
        .header("Authorization", "Bearer " + apiKey)
        .header("Accept", "application/json")
        .build();

    log.info("[阿里云模型] 发起真实调用，requestId={}，model={}，host={}，预算={}ms，证据 {} 条",
        request.getRequestId(), model, endpoint.host(), budgetMs, request.evidenceCount());

    try {
      // 单次调用上限取「本轮预算」与「读取超时」的较小值：预算优先，避免拖垮整轮问答。
      long callTimeout = Math.max(200, Math.min(budgetMs, defaultTimeoutMs));
      OkHttpClient scoped = httpClient.newBuilder()
          .callTimeout(callTimeout, TimeUnit.MILLISECONDS)
          .build();
      try (Response response = scoped.newCall(httpRequest).execute()) {
        int status = response.code();
        String body = readBody(response);
        if (status == 200) {
          return parseSuccess(body, startedAt, status);
        }
        return statusFailure(status, body, startedAt);
      }
    } catch (IOException e) {
      ModelErrorType type = classify(e);
      String detail = type == ModelErrorType.TIMEOUT
          ? "调用超时（预算 " + budgetMs + "ms）"
          : "网络异常：" + e.getClass().getSimpleName();
      log.warn("[阿里云模型] 调用失败，requestId={}，类型={}", request.getRequestId(), type);
      return ModelResult.failure(ModelMode.REAL, type, detail, elapsed(startedAt), null);
    } catch (RuntimeException e) {
      // OkHttp/解析层抛出的意外运行时异常：同样如实失败，不冒泡成 500。
      log.warn("[阿里云模型] 调用出现未预期异常，requestId={}，类型={}",
          request.getRequestId(), e.getClass().getSimpleName());
      return ModelResult.failure(ModelMode.REAL, ModelErrorType.UNKNOWN,
          "调用出现未预期异常：" + e.getClass().getSimpleName(), elapsed(startedAt), null);
    }
  }

  /** 200 响应：结构可解析才算成功，否则仍返回明确失败。 */
  private ModelResult parseSuccess(String body, long startedAt, int status) {
    AliyunChatResponseParser.Outcome outcome = AliyunChatResponseParser.parse(body);
    if (outcome instanceof AliyunChatResponseParser.Failure failure) {
      String detail = sanitize(failure.detail());
      log.warn("[阿里云模型] 响应不可用，类型={}，摘要={}", failure.errorType(), detail);
      return ModelResult.failure(ModelMode.REAL, failure.errorType(), detail,
          elapsed(startedAt), status);
    }
    AliyunChatResponseParser.Success success = (AliyunChatResponseParser.Success) outcome;
    log.info("[阿里云模型] 调用成功，model={}，耗时 {}ms，引用 {} 条",
        model, elapsed(startedAt), success.citedEvidenceIds().size());
    return ModelResult.success(ModelMode.REAL, success.answer(),
        success.citedEvidenceIds(), elapsed(startedAt), status);
  }

  /** 非 200 响应：按状态码归类，映射到既有错误分类（不新增枚举值）。 */
  private ModelResult statusFailure(int status, String body, long startedAt) {
    ModelErrorType type;
    if (status == 401 || status == 403) {
      type = ModelErrorType.AUTH_FAILED;
    } else if (status == 429) {
      type = ModelErrorType.RATE_LIMITED;
    } else if (status >= 500 && status <= 599) {
      type = ModelErrorType.UPSTREAM_SERVER_ERROR;
    } else if (status == 204) {
      type = ModelErrorType.EMPTY_RESPONSE;
    } else if (status >= 400 && status <= 499) {
      type = ModelErrorType.INVALID_STRUCTURE;
    } else {
      type = ModelErrorType.UNKNOWN;
    }
    String detail = "上游 HTTP " + status
        + (body == null || body.isBlank() ? "" : "：" + AliyunRedaction.summarize(body, MAX_DETAIL_CHARS));
    log.warn("[阿里云模型] 上游返回非 200，status={}，归类={}", status, type);
    return ModelResult.failure(ModelMode.REAL, type, sanitize(detail),
        elapsed(startedAt), status);
  }

  /**
   * 出站前的最后一道脱敏：先按<b>本次实际使用的凭据值</b>精确擦除，再按形态兜底。
   *
   * <p>只靠正则是不够的——阿里云 key 通常形如 {@code sk-xxx}，但网关回显的可能是 key 的
   * 别名字段、内部 token 或任意自定义串。既然本类手里就有真实凭据，最可靠的做法是
   * 「凡是包含这个值的字符串，一律替换成掩码」，再用 {@link AliyunRedaction} 兜住
   * 不认识的形态（多个上游、代理注入等场景）。
   */
  private String sanitize(String text) {
    if (text == null) {
      return null;
    }
    String cleaned = text;
    if (!isBlank(apiKey)) {
      cleaned = cleaned.replace(apiKey, AliyunRedaction.MASK);
    }
    return AliyunRedaction.redact(cleaned);
  }

  /** 读取响应体，带大小保护；读取失败按网络异常处理。 */
  private String readBody(Response response) throws IOException {
    ResponseBody responseBody = response.body();
    if (responseBody == null) {
      return "";
    }
    // 不能先 string() 再判断长度：那已经把整个响应读进内存，超大响应仍会打爆堆。
    // 这里先按上限请求缓冲，超出上限直接拒绝，内存占用被限制在 limit 附近。
    long limitBytes = (long) MAX_RESPONSE_CHARS * 4 + 1;
    okio.BufferedSource source = responseBody.source();
    boolean exceeded = source.request(limitBytes);
    String text = source.readUtf8();
    if (exceeded || text.length() > MAX_RESPONSE_CHARS) {
      throw new IOException("响应体超过 " + MAX_RESPONSE_CHARS + " 字符");
    }
    return text;
  }

  /**
   * 把 IOException 归类到既有错误分类。
   *
   * <p>刻意不依赖上层 {@code ReliabilityService.classify}：模型层不应反向依赖业务服务层。
   * 两侧分类口径保持一致（超时/网络），只是各自实现。
   */
  static ModelErrorType classify(IOException e) {
    if (e instanceof SocketTimeoutException || e instanceof InterruptedIOException) {
      return ModelErrorType.TIMEOUT;
    }
    if (e instanceof ConnectException || e instanceof NoRouteToHostException
        || e instanceof UnknownHostException) {
      return ModelErrorType.NETWORK_ERROR;
    }
    return ModelErrorType.NETWORK_ERROR;
  }

  private static boolean isBlank(String value) {
    return value == null || value.trim().isEmpty();
  }

  private static long elapsed(long startedAt) {
    return Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
  }

  /** 模型名称（测试与审计使用，不是密钥）。 */
  public String getModel() {
    return model;
  }

  /** 完整请求地址（不含任何凭据）。 */
  public String getEndpoint() {
    return endpoint.toString();
  }

  public AliyunProtocol getProtocol() {
    return protocol;
  }

  /** 只回答「是否已配置」，不输出内容。 */
  public boolean hasApiKey() {
    return !isBlank(apiKey);
  }

  /** 供日志/诊断使用的脱敏描述。 */
  @Override
  public String toString() {
    return "AliyunDashScopeModelClient{provider=" + PROVIDER + ", protocol="
        + protocol.configValue() + ", model=" + model + ", endpoint=" + endpoint
        + ", apiKey=" + (hasApiKey() ? "<configured>" : "<unset>") + '}';
  }
}
