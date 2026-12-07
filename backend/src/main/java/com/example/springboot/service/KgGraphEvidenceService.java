package com.example.springboot.service;

import static org.neo4j.driver.Values.parameters;

import com.example.springboot.entity.GraphEvidence;
import com.example.springboot.entity.RecognizedEntity;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.springframework.stereotype.Service;

/**
 * M3 图谱证据整理：在实体识别的基础上，查询 Neo4j 一跳关系并组装三元组证据。
 *
 * <p>查询覆盖两个方向：
 * <ul>
 *   <li>出向：命中实体作为起点，{@code (n)-[r]->(m)}；</li>
 *   <li>入向：命中实体作为终点，{@code (m)-[r]->(n)}，保证「软件工程属于哪个学院」
 *       这类以目标实体提问的句子也能取到关系。</li>
 * </ul>
 * 同一条三元组按「起点|关系|终点」去重；查不到关系时返回空列表，不补造证据。
 */
@Service
public class KgGraphEvidenceService {

  private final Driver driver;
  private final KgEntityRecognizeService recognizeService;

  public KgGraphEvidenceService(Driver driver, KgEntityRecognizeService recognizeService) {
    this.driver = driver;
    this.recognizeService = recognizeService;
  }

  /**
   * 识别问句实体并整理对应的一跳图谱证据。
   *
   * @param question 用户原始问句
   * @return 三元组证据列表；无实体或无关系时返回空列表
   */
  public List<GraphEvidence> findEvidences(String question) {
    return findEvidences(recognizeService.recognize(question));
  }

  /**
   * 基于已识别实体查询一跳关系并组装证据。
   *
   * @param entities 已识别的实体列表
   * @return 三元组证据列表
   */
  public List<GraphEvidence> findEvidences(List<RecognizedEntity> entities) {
    List<GraphEvidence> evidences = new ArrayList<>();
    if (entities == null || entities.isEmpty()) {
      return evidences;
    }
    Set<String> seen = new HashSet<>();
    try (Session session = driver.session()) {
      for (RecognizedEntity entity : entities) {
        String name = entity.getName();
        queryRelations(session, name, true, evidences, seen);
        queryRelations(session, name, false, evidences, seen);
      }
    }
    return evidences;
  }

  /**
   * 查询单个实体的一跳关系。
   *
   * @param outgoing true 查出向关系，false 查入向关系
   */
  private void queryRelations(Session session, String name, boolean outgoing,
      List<GraphEvidence> evidences, Set<String> seen) {
    String cypher = outgoing
        ? "MATCH (n)-[r]->(m) WHERE n.name = $name "
            + "RETURN labels(n) AS sourceLabels, n.name AS source, "
            + "COALESCE(r.name, type(r)) AS relation, labels(m) AS targetLabels, m.name AS target"
        : "MATCH (m)-[r]->(n) WHERE n.name = $name "
            + "RETURN labels(m) AS sourceLabels, m.name AS source, "
            + "COALESCE(r.name, type(r)) AS relation, labels(n) AS targetLabels, n.name AS target";
    Result result = session.run(cypher, parameters("name", name));
    while (result.hasNext()) {
      Record record = result.next();
      String source = record.get("source").asString();
      String relation = record.get("relation").asString();
      String target = record.get("target").asString();
      String key = source + "|" + relation + "|" + target;
      if (seen.add(key)) {
        List<String> sourceLabels = record.get("sourceLabels").asList(value -> value.asString());
        List<String> targetLabels = record.get("targetLabels").asList(value -> value.asString());
        evidences.add(new GraphEvidence(
            sourceLabels.isEmpty() ? "" : sourceLabels.get(0), source, relation,
            targetLabels.isEmpty() ? "" : targetLabels.get(0), target));
      }
    }
  }
}
