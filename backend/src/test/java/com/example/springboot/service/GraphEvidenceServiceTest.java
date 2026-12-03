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
 * <p>重点验证两件事：
 * <ol>
 *   <li>Cypher 必须参数化——用户问题里的词绝不能出现在语句正文里；</li>
 *   <li>来源标识只能来自真实图谱属性（bid / elementId），缺失时如实标注，不能编造。</li>
 * </ol>
 */
class GraphEvidenceServiceTest {

  private Driver driver;
  private Session session;
  private Result result;
  private GraphEvidenceService service;

  @BeforeEach
  void setUp() {
    driver = mock(Driver.class);
    session = mock(Session.class);
    result = mock(Result.class);
    // 部分用例（词数不足、空输入）不会真正发起查询，故用 lenient 允许未使用的桩。
    lenient().when(driver.session()).thenReturn(session);
    lenient().when(session.run(anyString(), any(Value.class))).thenReturn(result);
    service = new GraphEvidenceService(driver);
  }

  private Record record(String subject, Value subjectBid, String relationType,
      String object, Value objectBid, String elementId) {
    Record record = mock(Record.class);
    when(record.get("subjectName")).thenReturn(Values.value(subject));
    when(record.get("subjectBid")).thenReturn(subjectBid);
    when(record.get("relationType")).thenReturn(Values.value(relationType));
    when(record.get("relationName")).thenReturn(Values.value(relationType));
    when(record.get("objectName")).thenReturn(Values.value(object));
    when(record.get("objectBid")).thenReturn(objectBid);
    when(record.get("relationElementId")).thenReturn(Values.value(elementId));
    return record;
  }

  @Test
  @DisplayName("正常命中：证据内容与来源标识都来自图谱真实字段")
  void mapsRecordToEvidence() {
    Record record = record("张三", Values.value(1), "职称", "教授", Values.value(2), "4:abc:0");
    when(result.hasNext()).thenReturn(true, false);
    when(result.next()).thenReturn(record);

    List<Evidence> evidence = service.retrieve(new String[] {"张三", "职称"});

    assertThat(evidence).hasSize(1);
    Evidence item = evidence.get(0);
    assertThat(item.getSourceType()).isEqualTo(GraphEvidenceService.SOURCE_TYPE);
    assertThat(item.getSourceId()).isEqualTo("bid:1|rel:4:abc:0|bid:2");
    assertThat(item.getContent()).isEqualTo("张三的职称是教授");
    assertThat(item.getSourceSnapshot()).isEqualTo("(张三)-[职称]->(教授)");
    assertThat(item.getScore()).isNull();
  }

  @Test
  @DisplayName("Cypher 必须参数化：语句里不出现用户提问的词")
  void cypherIsParameterized() {
    when(result.hasNext()).thenReturn(false);

    service.retrieve(new String[] {"张三", "职称"});

    ArgumentCaptor<String> cypher = ArgumentCaptor.forClass(String.class);
    verify(session).run(cypher.capture(), any(Value.class));
    assertThat(cypher.getValue()).contains("$subject").contains("$relation");
    assertThat(cypher.getValue()).doesNotContain("张三").doesNotContain("职称");
  }

  @Test
  @DisplayName("节点缺少 bid：来源标识如实标注，不伪造业务 ID")
  void missingBidIsMarkedInsteadOfFabricated() {
    Record record = record("张三", Values.NULL, "职称", "教授", Values.NULL, "4:abc:7");
    when(result.hasNext()).thenReturn(true, false);
    when(result.next()).thenReturn(record);

    List<Evidence> evidence = service.retrieve(new String[] {"张三", "职称"});

    assertThat(evidence.get(0).getSourceId())
        .isEqualTo("node:unknown|rel:4:abc:7|node:unknown");
  }

  @Test
  @DisplayName("无命中：返回空列表，不抛异常")
  void noMatchReturnsEmptyList() {
    when(result.hasNext()).thenReturn(false);

    assertThat(service.retrieve(new String[] {"张三", "职称"})).isEmpty();
  }

  @Test
  @DisplayName("词数不足两个：不发起查询，直接返回空")
  void singleTermSkipsQuery() {
    assertThat(service.retrieve(new String[] {"张三"})).isEmpty();
    verify(session, never()).run(anyString(), any(Value.class));
  }

  @Test
  @DisplayName("图谱异常向上抛出，由检索层记为 FAILED（不能吞掉当成无知识）")
  void driverFailurePropagates() {
    when(session.run(anyString(), any(Value.class)))
        .thenThrow(new ServiceUnavailableException("neo4j down"));

    assertThatThrownBy(() -> service.retrieve(new String[] {"张三", "职称"}))
        .isInstanceOf(ServiceUnavailableException.class);
  }

  @Test
  @DisplayName("空数组/空词：安全返回空列表")
  void handlesEmptyInput() {
    assertThat(service.retrieve(null)).isEmpty();
    assertThat(service.retrieve(new String[] {"", "   "})).isEmpty();
  }
}
