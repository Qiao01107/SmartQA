package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.GraphTriple;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.neo4j.driver.Value;
import org.neo4j.driver.Values;
import org.neo4j.driver.exceptions.ServiceUnavailableException;

/**
 * 图谱证据层单测（Neo4j 用 Mock，不依赖真实实例）。
 *
 * <p>覆盖 M3 的六类要求：实体识别、同名消歧、真实 bid、参数化、方向、无证据不伪造；
 * 以及故障向上抛出（由检索层记 FAILED）。
 *
 * <p>注意：Mockito 不允许在 {@code when(...)} 的参数里再调用 {@code when(...)}，
 * 因此所有 Record / Result 都先在局部变量里构造好，再统一 stub。
 */
class GraphEvidenceServiceTest {

  private Driver driver;
  private Session session;
  private GraphEvidenceService service;

  @BeforeEach
  void setUp() {
    driver = mock(Driver.class);
    session = mock(Session.class);
    lenient().when(driver.session()).thenReturn(session);
    service = new GraphEvidenceService(driver, new QueryNormalizer());
  }

  /** 构造实体查询结果行（name / bid / labels / degree）。 */
  private Record entityRecord(String name, Long bid, int degree) {
    Record record = mock(Record.class);
    when(record.get("name")).thenReturn(Values.value(name));
    when(record.get("bid")).thenReturn(Values.value(bid));
    when(record.get("labels")).thenReturn(Values.value(List.of("Person")));
    when(record.get("degree")).thenReturn(Values.value((long) degree));
    return record;
  }

  /** 构造关系查询结果行（subject / subjectBid / relation / object / objectBid / relationId）。 */
  private Record relationRecord(String subject, Value subjectBid, String relation, String object,
      Value objectBid, String relationId) {
    Record record = mock(Record.class);
    when(record.get("subject")).thenReturn(Values.value(subject));
    when(record.get("subjectBid")).thenReturn(subjectBid);
    when(record.get("relation")).thenReturn(Values.value(relation));
    when(record.get("object")).thenReturn(Values.value(object));
    when(record.get("objectBid")).thenReturn(objectBid);
    when(record.get("relationId")).thenReturn(Values.value(relationId));
    return record;
  }

  private Result resultOf(List<Record> records) {
    Result result = mock(Result.class);
    if (records.isEmpty()) {
      when(result.hasNext()).thenReturn(false);
      return result;
    }
    Boolean[] flags = new Boolean[records.size() + 1];
    for (int i = 0; i < records.size(); i++) {
      flags[i] = true;
    }
    flags[records.size()] = false;
    when(result.hasNext()).thenReturn(flags[0], Arrays.copyOfRange(flags, 1, flags.length));
    Record[] rest = records.subList(1, records.size()).toArray(new Record[0]);
    if (rest.length == 0) {
      when(result.next()).thenReturn(records.get(0));
    } else {
      when(result.next()).thenReturn(records.get(0), rest);
    }
    return result;
  }

  /** 依次返回「实体查询结果」与「关系查询结果」。 */
  private void stubQueries(List<Record> entityRows, List<Record> relationRows) {
    Result entityResult = resultOf(entityRows);
    Result relationResult = resultOf(relationRows);
    when(session.run(anyString(), any(Value.class))).thenReturn(entityResult, relationResult);
  }

  @Test
  @DisplayName("实体属性也能作为证据：软件工程的概念 → 属性事实，技术字段不参与")
  void propertyFactBecomesEvidence() {
    Record entity = entityRecord("软件工程", 6L, 2);
    Record property = mock(Record.class);
    when(property.get("subject")).thenReturn(Values.value("软件工程"));
    when(property.get("props")).thenReturn(Values.value(java.util.Map.of(
        "概念", "软件工程是一门研究工程化构建软件的学科",
        "bid", 6L)));

    Result entityResult = resultOf(List.of(entity));
    Result relationResult = resultOf(List.of());
    Result propertyResult = resultOf(List.of(property));
    when(session.run(anyString(), any(Value.class)))
        .thenReturn(entityResult, relationResult, propertyResult);

    List<Evidence> evidence = service.retrieve(List.of("软件工程", "概念"), "软件工程的概念");

    assertThat(evidence).hasSize(1);
    Evidence item = evidence.get(0);
    assertThat(item.getContent())
        .isEqualTo("软件工程的概念是软件工程是一门研究工程化构建软件的学科");
    assertThat(item.getRetrievalMethod()).isEqualTo(GraphEvidenceService.RETRIEVAL_METHOD_PROPERTY);
    assertThat(item.getSourceId()).isEqualTo("bid:6|prop:概念|bid:6");
    // 技术字段（bid）不能变成知识：它不在证据内容里。
    assertThat(item.getContent()).doesNotContain("bid");
  }

  @Test
  @DisplayName("正常命中：内容、来源标识、三元组都来自图谱真实字段")
  void mapsRecordToEvidence() {
    Record entity = entityRecord("张三", 1L, 2);
    Record relation = relationRecord("张三", Values.value(1L), "职称", "教授",
        Values.value(2L), "4:abc:0");
    stubQueries(List.of(entity), List.of(relation));

    List<Evidence> evidence = service.retrieve(List.of("张三", "职称"), "张三的职称是什么");

    assertThat(evidence).hasSize(1);
    Evidence item = evidence.get(0);
    assertThat(item.getSourceType()).isEqualTo(GraphEvidenceService.SOURCE_TYPE);
    assertThat(item.getSourceId()).isEqualTo("bid:1|rel:4:abc:0|bid:2");
    assertThat(item.getContent()).isEqualTo("张三的职称是教授");
    assertThat(item.getSourceSnapshot()).isEqualTo("(张三)-[职称]->(教授)");
    assertThat(item.getScore()).isNull();
    GraphTriple triple = item.getTriple();
    assertThat(triple).isNotNull();
    assertThat(triple.getSubject()).isEqualTo("张三");
    assertThat(triple.getSubjectBid()).isEqualTo(1L);
    assertThat(triple.getRelation()).isEqualTo("职称");
    assertThat(triple.getRelationId()).isEqualTo("4:abc:0");
    assertThat(triple.getObject()).isEqualTo("教授");
    assertThat(triple.getObjectBid()).isEqualTo(2L);
    assertThat(triple.getDirection()).isEqualTo(GraphEvidenceService.DIRECTION_OUTGOING);
  }

  @Test
  @DisplayName("Cypher 必须参数化：语句里不出现用户提问的词")
  void cypherIsParameterized() {
    Result empty = resultOf(List.of());
    when(session.run(anyString(), any(Value.class))).thenReturn(empty);

    service.retrieve(List.of("张三", "职称"), "张三的职称是什么");

    ArgumentCaptor<String> cypher = ArgumentCaptor.forClass(String.class);
    verify(session).run(cypher.capture(), any(Value.class));
    assertThat(cypher.getValue()).contains("$names").doesNotContain("张三").doesNotContain("职称");
  }

  @Test
  @DisplayName("节点缺少 bid：来源标识如实标注，不伪造业务 ID")
  void missingBidIsMarkedInsteadOfFabricated() {
    Record entity = entityRecord("张三", 1L, 1);
    Record relation = relationRecord("张三", Values.NULL, "职称", "教授", Values.NULL, "4:abc:7");
    stubQueries(List.of(entity), List.of(relation));

    List<Evidence> evidence = service.retrieve(List.of("张三", "职称"), "张三的职称是什么");

    assertThat(evidence.get(0).getSourceId())
        .isEqualTo("node:unknown|rel:4:abc:7|node:unknown");
    assertThat(evidence.get(0).getTriple().getSubjectBid()).isNull();
  }

  @Test
  @DisplayName("实体不存在：返回空列表，且不再发起关系查询")
  void noEntityReturnsEmptyList() {
    Result empty = resultOf(List.of());
    when(session.run(anyString(), any(Value.class))).thenReturn(empty);

    assertThat(service.retrieve(List.of("王五", "职称"), "王五的职称是什么")).isEmpty();
    // 只发生一次实体查询。
    verify(session).run(anyString(), any(Value.class));
  }

  @Test
  @DisplayName("空词列表：不发起任何查询")
  void emptyTermsSkipQuery() {
    assertThat(service.retrieve(List.of(), "任意问题")).isEmpty();
    assertThat(service.retrieve(null, null)).isEmpty();
    verify(session, never()).run(anyString(), any(Value.class));
  }

  @Test
  @DisplayName("图谱异常向上抛出，由检索层记为 FAILED（不能吞掉当成无知识）")
  void driverFailurePropagates() {
    when(session.run(anyString(), any(Value.class)))
        .thenThrow(new ServiceUnavailableException("neo4j down"));

    assertThatThrownBy(() -> service.retrieve(List.of("张三", "职称"), "张三的职称是什么"))
        .isInstanceOf(ServiceUnavailableException.class);
  }

  @Test
  @DisplayName("同名实体消歧：按关系数降序取第一个，并记录候选数量")
  void disambiguationPicksHighestDegree() {
    Record first = entityRecord("张三", 1L, 5);
    Record second = entityRecord("张三", 9L, 1);
    Record relation = relationRecord("张三", Values.value(1L), "职称", "教授",
        Values.value(2L), "4:abc:1");
    stubQueries(List.of(first, second), List.of(relation));

    List<Evidence> evidence = service.retrieve(List.of("张三", "职称"), "张三的职称是什么");

    assertThat(evidence).hasSize(1);
    assertThat(evidence.get(0).getTriple().getSubjectBid()).isEqualTo(1L);
    assertThat(evidence.get(0).getTriple().getAmbiguousCandidates()).isEqualTo(2);
  }

  @Test
  @DisplayName("关系方向：含「谁」时按入向查询，三元组主语仍是真实关系起点")
  void incomingDirectionForWhoQuestion() {
    Record entity = entityRecord("计算机学院", 3L, 1);
    Record relation = relationRecord("张三", Values.value(1L), "所属", "计算机学院",
        Values.value(3L), "4:abc:2");
    stubQueries(List.of(entity), List.of(relation));

    List<Evidence> evidence = service.retrieve(List.of("所属", "计算机学院"), "谁属于计算机学院");

    assertThat(evidence).hasSize(1);
    Evidence item = evidence.get(0);
    assertThat(item.getContent()).isEqualTo("张三的所属是计算机学院");
    assertThat(item.getTriple().getDirection()).isEqualTo(GraphEvidenceService.DIRECTION_INCOMING);
    assertThat(item.getTriple().getSubject()).isEqualTo("张三");
    assertThat(item.getTriple().getObject()).isEqualTo("计算机学院");
  }

  @Test
  @DisplayName("问题未提及的关系不返回：实体存在但关系词不匹配时为空")
  void relationNotMentionedReturnsNothing() {
    Record entity = entityRecord("张三", 1L, 2);
    stubQueries(List.of(entity), List.of());

    assertThat(service.retrieve(List.of("张三", "邮箱"), "张三的邮箱是什么")).isEmpty();
  }

  @Test
  @DisplayName("关系数量有上限：单次查询最多返回 10 条，超出部分被截断")
  void relationQueryIsBounded() {
    Record entity = entityRecord("张三", 1L, 20);
    List<Record> many = new ArrayList<>();
    for (int i = 0; i < 15; i++) {
      many.add(relationRecord("张三", Values.value(1L), "职称", "教授" + i,
          Values.value(2L), "4:abc:" + i));
    }
    stubQueries(List.of(entity), many);

    List<Evidence> evidence = service.retrieve(List.of("张三", "职称"), "张三的职称是什么");

    assertThat(evidence).hasSize(10);
  }
}
