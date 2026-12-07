package com.example.springboot.controller;

import com.example.springboot.dto.Evidence;
import com.example.springboot.entity.RecognizedEntity;
import com.example.springboot.service.GraphEvidenceService;
import com.example.springboot.service.KgEntityRecognizeService;
import com.example.springboot.service.QueryNormalizer;
import com.example.springboot.service.TokenizerService;
import com.example.springboot.tools.Payload;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识图谱问答（M3）调试/自测入口。
 *
 * <p>主链路证据由统一问答 {@code /qa/ask} 经 {@link GraphEvidenceService} 检索并组装进
 * {@code QaResponse.evidence}；本控制器只保留两个联调自测接口，不改动主链路：
 * <ul>
 *   <li>{@code POST /kg_recognize}：返回问句命中的图谱实体（内部识别调试）；</li>
 *   <li>{@code POST /kg_evidence}：复用统一链路的图谱证据检索，返回与主链路同构的
 *       {@link Evidence} / {@link com.example.springboot.dto.GraphTriple} 列表，
 *       便于前后端按统一契约联调。</li>
 * </ul>
 */
@RestController
public class KgQueryController {

  private final KgEntityRecognizeService entityRecognizeService;
  private final GraphEvidenceService graphEvidenceService;
  private final TokenizerService tokenizerService;
  private final QueryNormalizer queryNormalizer;

  public KgQueryController(KgEntityRecognizeService entityRecognizeService,
      GraphEvidenceService graphEvidenceService,
      TokenizerService tokenizerService,
      QueryNormalizer queryNormalizer) {
    this.entityRecognizeService = entityRecognizeService;
    this.graphEvidenceService = graphEvidenceService;
    this.tokenizerService = tokenizerService;
    this.queryNormalizer = queryNormalizer;
  }

  /**
   * 识别问句中涉及的图谱实体。
   *
   * <p>请求体：{@code {"question": "张三的职称是什么？"}}；
   * 返回命中的实体列表（id、label、name、matchedText），未命中返回空数组。
   */
  @PostMapping("/kg_recognize")
  public List<RecognizedEntity> recognize(@RequestBody Map<String, Object> map) {
    return entityRecognizeService.recognize(Payload.text(map, "question"));
  }

  /**
   * 复用统一链路检索一跳图谱证据（调试接口）。
   *
   * <p>请求体：{@code {"question": "张三的职称是什么？"}}；
   * 返回 {@code question / evidences}，evidences 字段结构与 {@code /qa/ask} 响应中的
   * {@code evidence[]} 完全一致；无命中返回空列表，不补造证据。
   */
  @PostMapping("/kg_evidence")
  public Map<String, Object> evidence(@RequestBody Map<String, Object> map) {
    String question = Payload.text(map, "question");
    List<String> terms = queryNormalizer.terms(tokenizerService.segment(question));
    List<Evidence> evidences = graphEvidenceService.retrieve(terms, question);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("question", question);
    body.put("evidences", evidences == null ? new ArrayList<>() : evidences);
    return body;
  }
}
