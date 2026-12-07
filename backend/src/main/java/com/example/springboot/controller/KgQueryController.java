package com.example.springboot.controller;

import com.example.springboot.entity.GraphEvidence;
import com.example.springboot.entity.RecognizedEntity;
import com.example.springboot.service.KgEntityRecognizeService;
import com.example.springboot.service.KgGraphEvidenceService;
import com.example.springboot.tools.Payload;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识图谱问答（M3）调试/查询入口。
 *
 * <p>当前提供实体识别与一跳证据整理两个调试接口，供前后端联调和接口自测使用；
 * 关系查询结果接入统一问答响应的部分，待与 M2/M1 对齐字段后再接入。
 */
@RestController
public class KgQueryController {

  private final KgEntityRecognizeService entityRecognizeService;
  private final KgGraphEvidenceService graphEvidenceService;

  public KgQueryController(KgEntityRecognizeService entityRecognizeService,
      KgGraphEvidenceService graphEvidenceService) {
    this.entityRecognizeService = entityRecognizeService;
    this.graphEvidenceService = graphEvidenceService;
  }

  /**
   * 识别问句中涉及的图谱实体。
   *
   * <p>请求体：{@code {"question": "张三的职称是什么？"}}；
   * 返回命中的实体列表（id、label、name、matchedText），未命中返回空数组。
   */
  @PostMapping("/kg_recognize")
  public List<RecognizedEntity> recognize(@RequestBody Map<String, Object> map) {
    String question = Payload.text(map, "question");
    return entityRecognizeService.recognize(question);
  }

  /**
   * 识别实体并整理一跳图谱证据（调试接口）。
   *
   * <p>请求体：{@code {"question": "张三的职称是什么？"}}；
   * 返回 {@code question / entities / evidences}，evidences 为三元组证据列表。
   */
  @PostMapping("/kg_evidence")
  public Map<String, Object> evidence(@RequestBody Map<String, Object> map) {
    String question = Payload.text(map, "question");
    List<RecognizedEntity> entities = entityRecognizeService.recognize(question);
    List<GraphEvidence> evidences = graphEvidenceService.findEvidences(entities);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("question", question);
    body.put("entities", entities);
    body.put("evidences", evidences);
    return body;
  }
}
