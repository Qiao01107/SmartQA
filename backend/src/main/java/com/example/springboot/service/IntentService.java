package com.example.springboot.service;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 问题意图识别：判断用户问的是实体的哪个「方面」。
 *
 * <p><b>为什么需要它</b>：模板匹配与 FAQ 只证明「词覆盖相近」，不证明问的是同一件事。
 * 例如模板 {@code 软件_0.4#工程_0.4} 会被「软件工程的特点」满分命中，而它绑定的答案是
 * 「什么是软件工程」的定义——不做意图识别，用户问「特点」就会拿到「定义」，
 * 这正是「固定答案」的来源。
 *
 * <p><b>为什么意图不依赖图谱词表</b>：「用户问的是特点」这件事与「图谱里有没有特点」
 * 无关。若按图谱词表判定，图谱缺这个方面时就被判成「没问方面」，于是又退回定义答案——
 * 等于把固定答案藏得更深。因此这里只做语言层面的意图识别，**是否有答案**才由图谱决定：
 * 有对应事实就答，没有就走兜底（并说明已收录哪些方面）。
 *
 * <p>不做任何模型调用，全部是确定性字符串判断，可被单测完全覆盖。
 */
@Service
public class IntentService {

  /**
   * 方面名 → 问法线索。
   *
   * <p>这些是「问法」词，不是演示数据：新增一个方面只需要在这里补一组同义问法，
   * 具体答什么仍然完全由图谱内容决定。
   */
  private static final Map<String, List<String>> FACET_CUES = Map.of(
      "概念", List.of("概念", "定义", "含义", "是什么意思", "是什么", "什么是", "指的是", "指什么"),
      "特点", List.of("特点", "特征", "特性", "性质", "优势"),
      "作用", List.of("作用", "用途", "意义", "价值"),
      "所属", List.of("所属", "属于", "归属", "隶属", "哪个学院", "哪个部门", "哪个单位"),
      "开设", List.of("开设", "哪些专业", "哪些课程", "什么课程", "开什么课"),
      "组成", List.of("组成", "构成", "包含", "包括", "含有", "哪些部分"));

  /**
   * 线索匹配顺序：具体方面优先，最泛的「概念」放最后。
   *
   * <p>否则「软件工程的特点是什么」会先命中「是什么」而被判成概念问题。
   * 显式的方面名（如句子里直接出现「特点」）在第一步就已处理，不受此顺序影响。
   */
  private static final List<String> CUE_ORDER =
      List.of("特点", "作用", "所属", "开设", "组成", "概念");

  private final QueryNormalizer queryNormalizer;

  public IntentService(QueryNormalizer queryNormalizer) {
    this.queryNormalizer = queryNormalizer;
  }

  /**
   * 识别问题所问的方面。
   *
   * @param question 原始问题，可为 null
   * @return 方面名；没有明显方面指向时返回 null（表示「没有限定方面」）
   */
  public String detectFacet(String question) {
    if (question == null) {
      return null;
    }
    String normalized = queryNormalizer.normalize(question);
    if (normalized.isEmpty()) {
      return null;
    }

    // 1) 问题里直接出现方面名（「软件工程的概念」「计算机学院的开设」）：取最长匹配，
    //    避免「所属关系」被更短的词截断。
    String direct = null;
    for (String facet : FACET_CUES.keySet()) {
      if (normalized.contains(facet) && (direct == null || facet.length() > direct.length())) {
        direct = facet;
      }
    }
    if (direct != null) {
      return direct;
    }

    // 2) 问法线索 → 方面，具体方面优先。
    for (String facet : CUE_ORDER) {
      for (String cue : FACET_CUES.getOrDefault(facet, List.of())) {
        if (normalized.contains(cue)) {
          return facet;
        }
      }
    }
    return null;
  }
}
