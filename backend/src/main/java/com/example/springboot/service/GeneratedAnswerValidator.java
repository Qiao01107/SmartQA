package com.example.springboot.service;

import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.GenerationAudit;
import com.example.springboot.model.ModelMode;
import com.example.springboot.model.ModelRequest;
import com.example.springboot.model.ModelResult;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 生成结果真实性校验。
 *
 * <p>模型输出的本质是「不可信文本」，必须逐条核对后才允许返回给用户。本类只做四件事：
 * <ol>
 *   <li><b>失败不伪装</b>：{@code success=false} 或空文本一律拒绝，绝不包装成
 *       SUCCESS + GENERATED；</li>
 *   <li><b>引用必须真实</b>：每个引用 ID 都必须属于本次 {@code allowedEvidenceIds}，
 *       否则整条生成作废（不裁剪、不「挑掉坏的那条」继续返回）；</li>
 *   <li><b>引用必须被使用</b>：被引用的证据要在回答文本里能找到足够重叠，防止「挂着来源
 *       但内容不是它支撑的」；</li>
 *   <li><b>篇幅不得离谱</b>：回答篇幅显著超过引用证据能支撑的长度时判为疑似无依据扩展。</li>
 * </ol>
 *
 * <p><b>能力边界（必须如实说明）</b>：第 3、4 条是<b>词面级启发式</b>，不是语义蕴含判定。
 * 本阶段没有引入任何 NLI / 事实核查模型（也不允许新增依赖），因此它<b>不能</b>证明
 * 「回答里每个事实都有依据」，只能拦住典型的编造、错引与长篇扩写。该局限已写入阶段报告，
 * 不得表述为「已实现事实级校验」。
 */
@Service
public class GeneratedAnswerValidator {

  /** 生成文本长度上限。 */
  public static final int MAX_ANSWER_LENGTH = 1000;

  /** 引用证据「确实被使用」的最低词面覆盖比例（初始配置，未做实验标定）。 */
  public static final double USED_RATIO_THRESHOLD = 0.6d;

  /** 回答篇幅相对引用证据总长的放行倍数（初始配置，未做实验标定）。 */
  public static final int MAX_EXPANSION_RATIO = 3;

  /** 放行的固定冗余字数（承接语、标点、连接词）。 */
  public static final int EXPANSION_SLACK = 60;

  /**
   * 校验一次生成结果。
   *
   * @param result  模型返回结果，可为 null
   * @param request 对应的调用输入（提供 allowedEvidenceIds 与证据正文）
   * @return 校验结论，永不返回 null
   */
  public GenerationAudit audit(ModelResult result, ModelRequest request) {
    if (request == null) {
      return GenerationAudit.rejected(GenerationAudit.MODEL_CALL_FAILED, "缺少模型请求上下文");
    }
    if (result == null) {
      return GenerationAudit.rejected(GenerationAudit.MODEL_CALL_FAILED, "模型未返回结果");
    }
    if (!result.isSuccess()) {
      return GenerationAudit.rejected(GenerationAudit.MODEL_CALL_FAILED,
          "模型调用失败：" + result.getErrorType());
    }
    if (result.getModelMode() == null || result.getModelMode() == ModelMode.DISABLED) {
      // 自称成功却又标 DISABLED：结构自相矛盾，不能采信。
      return GenerationAudit.rejected(GenerationAudit.MODEL_MODE_INVALID,
          "生成结果的 modelMode 非法：" + result.getModelMode());
    }
    String answer = result.getAnswer() == null ? "" : result.getAnswer().trim();
    if (answer.isEmpty()) {
      return GenerationAudit.rejected(GenerationAudit.EMPTY_ANSWER, "生成为空文本");
    }
    if (answer.length() > MAX_ANSWER_LENGTH) {
      return GenerationAudit.rejected(GenerationAudit.ANSWER_TOO_LONG,
          "生成文本 " + answer.length() + " 字，超过上限 " + MAX_ANSWER_LENGTH);
    }

    List<String> cited = distinctCitations(result.getCitedEvidenceIds());
    if (cited.isEmpty()) {
      return GenerationAudit.rejected(GenerationAudit.NO_CITATION, "生成结果没有任何引用");
    }
    if (!request.getAllowedEvidenceIds().containsAll(cited)) {
      List<String> forged = cited.stream()
          .filter(id -> !request.isAllowed(id))
          .toList();
      return GenerationAudit.rejected(GenerationAudit.FORGED_CITATION,
          "引用了不在允许列表中的证据：" + String.join("、", forged));
    }

    Set<String> answerGrams = bigrams(answer);
    int totalCitedLength = 0;
    for (String id : cited) {
      String content = contentOf(request, id);
      if (content == null) {
        // 允许列表里有 ID 但取不到正文：说明请求上下文与证据不一致，同样拒绝。
        return GenerationAudit.rejected(GenerationAudit.FORGED_CITATION,
            "引用证据在本次上下文中不存在：" + id);
      }
      totalCitedLength += content.length();
      if (overlapRatio(content, answerGrams) < USED_RATIO_THRESHOLD) {
        return GenerationAudit.rejected(GenerationAudit.UNUSED_CITATION,
            "引用的证据未被回答实际使用：" + id);
      }
    }

    int allowedLength = totalCitedLength * MAX_EXPANSION_RATIO + EXPANSION_SLACK;
    if (answer.length() > allowedLength) {
      return GenerationAudit.rejected(GenerationAudit.UNGROUNDED_EXPANSION,
          "回答 " + answer.length() + " 字，超出引用证据可支撑的 " + allowedLength + " 字");
    }
    return GenerationAudit.passed();
  }

  /** 去重并保持顺序；空白 ID 直接丢弃。 */
  private List<String> distinctCitations(List<String> cited) {
    Set<String> unique = new LinkedHashSet<>();
    if (cited != null) {
      for (String id : cited) {
        if (id != null && !id.trim().isEmpty()) {
          unique.add(id.trim());
        }
      }
    }
    return new ArrayList<>(unique);
  }

  private String contentOf(ModelRequest request, String evidenceId) {
    for (Evidence evidence : request.getEvidence()) {
      if (evidence != null && evidenceId.equals(evidence.getEvidenceId())) {
        String content = evidence.getContent();
        return content == null || content.isBlank() ? null : content;
      }
    }
    return null;
  }

  /** 证据词面被回答覆盖的比例。 */
  private double overlapRatio(String evidenceContent, Set<String> answerGrams) {
    Set<String> evidenceGrams = bigrams(evidenceContent);
    if (evidenceGrams.isEmpty()) {
      return 0d;
    }
    int hit = 0;
    for (String gram : evidenceGrams) {
      if (answerGrams.contains(gram)) {
        hit++;
      }
    }
    return (double) hit / evidenceGrams.size();
  }

  /** 去掉空白与标点后的二元切片集合。 */
  private Set<String> bigrams(String text) {
    String normalized = text == null ? "" : text.replaceAll("[\\s，。、；：？！,.;:?!（）()\\[\\]【】\"'“”]", "");
    Set<String> grams = new HashSet<>();
    for (int i = 0; i + 1 < normalized.length(); i++) {
      grams.add(normalized.substring(i, i + 2));
    }
    return grams;
  }
}
