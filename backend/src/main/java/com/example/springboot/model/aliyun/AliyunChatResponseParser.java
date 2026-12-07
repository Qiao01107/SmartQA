package com.example.springboot.model.aliyun;

import com.example.springboot.model.ModelErrorType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 OpenAI 兼容协议的响应体，并统一成「正文 + 引用 ID」两个字段。
 *
 * <p>原则：
 * <ol>
 *   <li><b>结构不符就报错，不做「猜字段」</b>：缺 {@code choices}、缺 {@code message.content}
 *       一律 {@link ModelErrorType#INVALID_STRUCTURE}，而不是把整个 JSON 当答案返回；</li>
 *   <li><b>空内容单独分类</b>：{@code 200} 但正文为空是 {@link ModelErrorType#EMPTY_RESPONSE}，
 *       不是一个「短回答」；</li>
 *   <li><b>引用只如实传达，不做过滤</b>：模型写了什么 ID 就返回什么 ID，
 *       合法性由 {@code GeneratedAnswerValidator} 判定。适配器若在这里「顺手挑掉非法 ID」，
 *       等于替校验层放行，属于绕过校验，明令禁止；</li>
 *   <li><b>不编造引用</b>：模型没给引用就返回空列表（随后校验层会以 NO_CITATION 拒绝），
 *       绝不把「允许引用的全部 ID」塞进去凑数。</li>
 * </ol>
 */
public final class AliyunChatResponseParser {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** 证据 ID 形态：{@code EV-} 前缀 + 字母数字（允许连字符，便于构造/伪造场景）。 */
  private static final Pattern EVIDENCE_ID = Pattern.compile("EV-[A-Za-z0-9][A-Za-z0-9_-]*");

  private AliyunChatResponseParser() {
  }

  /** 解析结果。成功或失败二选一，调用方必须显式分支处理。 */
  public sealed interface Outcome permits Success, Failure {
  }

  /**
   * 成功解析出的内容。
   *
   * @param answer            回答正文
   * @param citedEvidenceIds  模型声称引用的证据 ID（未做合法性过滤）
   */
  public record Success(String answer, List<String> citedEvidenceIds) implements Outcome {
    public Success {
      citedEvidenceIds = List.copyOf(citedEvidenceIds);
    }
  }

  /**
   * 解析失败。
   *
   * @param errorType 稳定的错误分类
   * @param detail    安全摘要（不含密钥、不含完整响应体）
   */
  public record Failure(ModelErrorType errorType, String detail) implements Outcome {
  }

  /**
   * 解析响应体。
   *
   * @param body HTTP 响应体原文，可为 null
   * @return 解析结果，永不为 null
   */
  public static Outcome parse(String body) {
    if (body == null || body.trim().isEmpty()) {
      return new Failure(ModelErrorType.EMPTY_RESPONSE, "上游响应体为空");
    }

    JsonNode root;
    try {
      root = MAPPER.readTree(body);
    } catch (Exception e) {
      return new Failure(ModelErrorType.INVALID_STRUCTURE,
          "响应不是合法 JSON：" + AliyunRedaction.summarize(body, 80));
    }
    if (root == null || !root.isObject()) {
      return new Failure(ModelErrorType.INVALID_STRUCTURE, "响应顶层不是 JSON 对象");
    }
    if (root.hasNonNull("error")) {
      // 上游把业务错误包在 200 里返回：不能当成功，也不能把 error.message 原样抛给用户。
      return new Failure(ModelErrorType.INVALID_STRUCTURE,
          "上游返回错误对象：" + AliyunRedaction.summarize(root.path("error").toString(), 120));
    }

    JsonNode choices = root.get("choices");
    if (choices == null || !choices.isArray() || choices.isEmpty()) {
      return new Failure(ModelErrorType.INVALID_STRUCTURE, "响应缺少非空的 choices 数组");
    }
    JsonNode message = choices.get(0).get("message");
    if (message == null || !message.isObject()) {
      return new Failure(ModelErrorType.INVALID_STRUCTURE, "choices[0] 缺少 message 对象");
    }
    JsonNode contentNode = message.get("content");
    if (contentNode == null || !contentNode.isTextual()) {
      return new Failure(ModelErrorType.INVALID_STRUCTURE, "message.content 缺失或不是字符串");
    }

    String content = contentNode.asText();
    if (content == null || content.trim().isEmpty()) {
      return new Failure(ModelErrorType.EMPTY_RESPONSE, "上游返回空内容");
    }

    String trimmed = stripCodeFence(content.trim());
    if (trimmed.startsWith("{")) {
      Outcome structured = parseStructured(trimmed);
      if (structured != null) {
        return structured;
      }
      // 是 JSON 但不符合约定结构：明确拒绝，避免把控制字段当正文展示。
      return new Failure(ModelErrorType.INVALID_STRUCTURE,
          "回答不是约定的 {answer, citedEvidenceIds} 结构");
    }

    // 纯文本回答：正文照用，引用从正文中的 EV- 标记里如实提取（可能为空）。
    return new Success(trimmed, extractIds(trimmed));
  }

  /**
   * 尝试按约定结构解析。
   *
   * @return 解析结果；当内容不是「带 answer 字段的 JSON 对象」时返回 null，由调用方判定为结构非法
   */
  private static Outcome parseStructured(String content) {
    JsonNode node;
    try {
      node = MAPPER.readTree(content);
    } catch (Exception e) {
      return null;
    }
    if (node == null || !node.isObject() || !node.hasNonNull("answer")) {
      return null;
    }
    String answer = node.path("answer").asText("").trim();
    if (answer.isEmpty()) {
      return new Failure(ModelErrorType.EMPTY_RESPONSE, "结构化回答中的 answer 为空");
    }
    List<String> cited = new ArrayList<>();
    JsonNode citations = node.has("citedEvidenceIds") ? node.get("citedEvidenceIds")
        : node.get("citations");
    if (citations != null && citations.isArray()) {
      for (JsonNode item : citations) {
        if (item != null && item.isTextual() && !item.asText().trim().isEmpty()) {
          cited.add(item.asText().trim());
        }
      }
    } else if (citations != null && citations.isTextual()) {
      cited.addAll(extractIds(citations.asText()));
    }
    if (cited.isEmpty()) {
      cited.addAll(extractIds(answer));
    }
    return new Success(answer, distinct(cited));
  }

  /** 从文本中提取所有 {@code EV-} 形式的证据 ID（去重、保序）。 */
  static List<String> extractIds(String text) {
    if (text == null || text.isEmpty()) {
      return List.of();
    }
    List<String> ids = new ArrayList<>();
    Matcher matcher = EVIDENCE_ID.matcher(text);
    while (matcher.find()) {
      String id = matcher.group();
      while (id.endsWith("-")) {
        id = id.substring(0, id.length() - 1);
      }
      ids.add(id);
    }
    return distinct(ids);
  }

  private static List<String> distinct(List<String> ids) {
    Set<String> unique = new LinkedHashSet<>();
    for (String id : ids) {
      if (id != null && !id.trim().isEmpty()) {
        unique.add(id.trim());
      }
    }
    return new ArrayList<>(unique);
  }

  /** 去掉常见的 ```json ... ``` 包裹。 */
  private static String stripCodeFence(String text) {
    if (!text.startsWith("```")) {
      return text;
    }
    String body = text.substring(3);
    if (body.startsWith("json") || body.startsWith("JSON")) {
      body = body.substring(4);
    }
    int end = body.lastIndexOf("```");
    if (end >= 0) {
      body = body.substring(0, end);
    }
    return body.trim();
  }
}
