package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 证据标识派生规则一致性（M3）。
 *
 * <p>背景：{@code evidenceId} 有两条产出路径——统一检索链路 {@link RetrievalService}
 * 在回填阶段「为空才补」，图谱证据则由 {@link GraphEvidenceService} 在构造时就带上。
 * 两条路径对同一枚三元组必须给出同一个标识，否则前端按 {@code evidenceId} 定位证据时，
 * {@code /qa/ask} 与 {@code /kg_evidence} 会对不上。
 *
 * <p>本类直接比对两处的哈希实现，而不是各自断言「格式像 EV-」——格式相同不代表值相同，
 * 只有值相同才算同构。用反射是为了不去改动检索层的可见性（该类不属 M3 维护范围）。
 */
class EvidenceIdConsistencyTest {

  @Test
  @DisplayName("E1 图谱与检索链路的 shortHash 对同一输入给出相同结果")
  void shortHashIsIdentical() throws Exception {
    Method retrievalHash = RetrievalService.class.getDeclaredMethod("shortHash", String.class);
    retrievalHash.setAccessible(true);
    Method graphHash = GraphEvidenceService.class.getDeclaredMethod("shortHash", String.class);
    graphHash.setAccessible(true);

    List<String> seeds = List.of(
        "GRAPH|bid:1|rel:5:5abeb116-0000-0000-0000-000000000000:0|bid:2|张三的职称是教授",
        "GRAPH|bid:3|rel:unknown|bid:6|计算机学院开设软件工程",
        "",
        "中文种子",
        "GRAPH|bid:1|rel:x|bid:2|");

    for (String seed : seeds) {
      String fromRetrieval = (String) retrievalHash.invoke(null, seed);
      String fromGraph = (String) graphHash.invoke(null, seed);
      assertThat(fromGraph)
          .as("同一 seed 必须得到同一 evidenceId 后缀：%s", seed)
          .isEqualTo(fromRetrieval);
    }
  }
}
