package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.springboot.dao.WeChatReplyMapper;
import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.RetrievalResult;
import com.example.springboot.dto.RetrievalSource;
import com.example.springboot.dto.SourceStatus;
import com.example.springboot.entity.Question;
import com.example.springboot.entity.QuestionTemplate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.neo4j.driver.exceptions.ServiceUnavailableException;

/**
 * 检索层单测。
 *
 * <p>覆盖三类最容易出错的地方：来源状态是否如实区分（OK/EMPTY/FAILED）、
 * 单源故障是否被隔离、证据是否只来自真实记录。
 *
 * <p>不依赖真实 MySQL / Neo4j：Mapper、图谱服务、分词器全部 Mock。
 */
@ExtendWith(MockitoExtension.class)
class RetrievalServiceTest {

  private static final String QUESTION = "计算机由什么组成";

  @Mock
  private WeChatReplyMapper weChatReplyMapper;

  @Mock
  private GraphEvidenceService graphEvidenceService;

  @Mock
  private TokenizerService tokenizerService;

  private final QueryNormalizer queryNormalizer = new QueryNormalizer();

  private final IntentService intentService = new IntentService(queryNormalizer);

  private RetrievalService retrievalService;

  @BeforeEach
  void setUp() {
    retrievalService = new RetrievalService(weChatReplyMapper, graphEvidenceService, tokenizerService,
        queryNormalizer, intentService);
  }

  private void terms(String... terms) {
    when(tokenizerService.segment(anyString())).thenReturn(terms);
  }

  private static Question question(int id, String text, String answer, String status) {
    return new Question(id, text, answer, status);
  }

  private static QuestionTemplate template(int questionId, String content) {
    return new QuestionTemplate(questionId, content, "标准问法");
  }

  private static Evidence graphEvidence(String sourceId, String content) {
    Evidence evidence = new Evidence();
    evidence.setSourceType(GraphEvidenceService.SOURCE_TYPE);
    evidence.setSourceId(sourceId);
    evidence.setContent(content);
    evidence.setRetrievalMethod(GraphEvidenceService.RETRIEVAL_METHOD);
    return evidence;
  }

  private static RetrievalSource source(RetrievalResult result, String type) {
    return result.getSources().stream()
        .filter(item -> type.equals(item.getSourceType()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("缺少来源状态：" + type));
  }

  @Test
  @DisplayName("问「特点」：模板绑定的「什么是软件工程」不再顶上来，改为说明已收录哪些方面")
  void facetQuestionDoesNotReuseDefinitionAnswer() {
    String question = "软件工程的特点是什么";
    when(tokenizerService.segment(anyString())).thenReturn(new String[] {"软件工程", "特点"});
    when(weChatReplyMapper.findActiveQuestionByExact(question)).thenReturn(null);
    when(weChatReplyMapper.findActiveTemplates(anyInt()))
        .thenReturn(List.of(template(7, "软件_0.4#工程_0.4")));
    when(weChatReplyMapper.findActiveQuestionById(7))
        .thenReturn(question(7, "什么是软件工程", "软件工程是研究用工程化方法构建软件的学科", "1"));
    when(graphEvidenceService.retrieve(anyList(), anyString())).thenReturn(List.of());
    when(graphEvidenceService.resolveEntityName(anyList())).thenReturn("软件工程");
    when(graphEvidenceService.facetsOf("软件工程")).thenReturn(List.of("概念", "所属"));
    when(graphEvidenceService.examples(anyInt())).thenReturn(List.of("软件工程的概念是什么"));

    RetrievalResult result = retrievalService.retrieve(question);

    assertThat(result.getAskedFacet()).isEqualTo("特点");
    // 关键：定义不再是「特点」的答案——既没有直答，模板证据也被挡掉。
    assertThat(result.hasDirectAnswer()).isFalse();
    assertThat(result.getEvidence()).isEmpty();
    assertThat(result.getResolvedEntity()).isEqualTo("软件工程");
    assertThat(result.getAvailableFacets()).contains("概念", "所属");
    assertThat(result.getExampleQuestions()).contains("软件工程的概念是什么");
  }

  @Test
  @DisplayName("问「所属」：只保留所属方面的图谱事实，并据此直答")
  void facetQuestionKeepsMatchingGraphFact() {
    String question = "软件工程属于哪个学院";
    Evidence evidence = graphEvidence("bid:6|rel:r1|bid:3", "软件工程的所属是计算机学院");
    evidence.setSourceSnapshot("(软件工程)-[所属]->(计算机学院)");
    when(tokenizerService.segment(anyString()))
        .thenReturn(new String[] {"软件工程", "属于", "哪个", "学院"});
    when(weChatReplyMapper.findActiveQuestionByExact(question)).thenReturn(null);
    when(weChatReplyMapper.findActiveTemplates(anyInt())).thenReturn(List.of());
    when(graphEvidenceService.retrieve(anyList(), anyString())).thenReturn(List.of(evidence));

    RetrievalResult result = retrievalService.retrieve(question);

    assertThat(result.getAskedFacet()).isEqualTo("所属");
    assertThat(result.hasDirectAnswer()).isTrue();
    assertThat(result.getDirectAnswer()).isEqualTo("软件工程的所属是计算机学院");
    assertThat(result.getAnswerSourceType()).isEqualTo(RetrievalService.SOURCE_GRAPH);
  }

  @Test
  @DisplayName("FAQ 精确命中：返回 DIRECT 答案，来源 ID 就是真实 question.id")
  void faqExactHitProducesDirectAnswerWithRealSourceId() {
    terms("计算机", "组成");
    when(weChatReplyMapper.findActiveQuestionByExact(QUESTION))
        .thenReturn(question(42, QUESTION, "计算机由硬件系统和软件系统组成", "1"));

    RetrievalResult result = retrievalService.retrieve(QUESTION);

    assertThat(result.hasDirectAnswer()).isTrue();
    assertThat(result.getDirectAnswer()).isEqualTo("计算机由硬件系统和软件系统组成");
    assertThat(result.getAnswerSourceType()).isEqualTo(RetrievalService.SOURCE_FAQ);
    assertThat(result.getEvidence()).hasSize(1);

    Evidence evidence = result.getEvidence().get(0);
    assertThat(evidence.getSourceType()).isEqualTo(RetrievalService.SOURCE_FAQ);
    assertThat(evidence.getSourceId()).isEqualTo("42");
    assertThat(evidence.getEvidenceId()).startsWith("EV-");
    assertThat(evidence.getRetrievedAt()).isNotBlank();
    assertThat(evidence.getRetrievalMethod()).isEqualTo("MYSQL_FAQ_EXACT");
    // 本阶段三源都没有版本列，不允许编造版本号。
    assertThat(evidence.getSourceVersion()).isNull();
  }

  @Test
  @DisplayName("FAQ 命中但答案是空串：不得当作命中，也不返回空答案")
  void faqBlankAnswerIsNotTreatedAsHit() {
    terms("计算机");
    // 即使 Mapper 因数据异常返回了空答案行，检索层也必须再挡一次。
    when(weChatReplyMapper.findActiveQuestionByExact(QUESTION))
        .thenReturn(question(7, QUESTION, "   ", "1"));

    RetrievalResult result = retrievalService.retrieve(QUESTION);

    assertThat(result.hasDirectAnswer()).isFalse();
    assertThat(result.getEvidence()).isEmpty();
    assertThat(source(result, RetrievalService.SOURCE_FAQ).getStatus())
        .isEqualTo(SourceStatus.EMPTY);
  }

  @Test
  @DisplayName("模板命中但指向已停用问题：过滤掉，不作为答案")
  void disabledTemplateIsFilteredOut() {
    terms("计算机", "组成");
    when(weChatReplyMapper.findActiveTemplates(anyInt()))
        .thenReturn(List.of(template(9, "计算机_0.9#组成_0.5")));
    // 停用问题在带状态过滤的查询里查不到，返回 null。
    when(weChatReplyMapper.findActiveQuestionById(9)).thenReturn(null);

    RetrievalResult result = retrievalService.retrieve(QUESTION);

    assertThat(result.hasDirectAnswer()).isFalse();
    assertThat(source(result, RetrievalService.SOURCE_TEMPLATE).getStatus())
        .isEqualTo(SourceStatus.EMPTY);
  }

  @Test
  @DisplayName("模板权重格式非法：跳过脏分项，不抛异常")
  void malformedTemplateWeightDoesNotBreakRetrieval() {
    terms("计算机");
    when(weChatReplyMapper.findActiveTemplates(anyInt()))
        .thenReturn(List.of(template(3, "计算机_abc#组成_0.2")));

    RetrievalResult result = retrievalService.retrieve(QUESTION);

    assertThat(result.hasDirectAnswer()).isFalse();
    assertThat(source(result, RetrievalService.SOURCE_TEMPLATE).getStatus())
        .isEqualTo(SourceStatus.EMPTY);
  }

  @Test
  @DisplayName("模板正常命中：只产出证据，不写 directAnswer（模板不得抢占直答）")
  void templateHitProducesEvidenceWithoutDirectAnswer() {
    terms("计算机", "组成");
    when(weChatReplyMapper.findActiveTemplates(anyInt()))
        .thenReturn(List.of(template(11, "计算机_0.4#组成_0.3")));
    when(weChatReplyMapper.findActiveQuestionById(11))
        .thenReturn(question(11, "计算机由什么组成", "由硬件和软件组成", "1"));

    RetrievalResult result = retrievalService.retrieve(QUESTION);

    // 模板命中只证明「词覆盖相近」，答案交给上层生成/降级使用，不再独占 directAnswer。
    assertThat(result.hasDirectAnswer()).isFalse();
    assertThat(result.getAnswerSourceType()).isNull();
    assertThat(source(result, RetrievalService.SOURCE_TEMPLATE).getStatus())
        .isEqualTo(SourceStatus.OK);

    Evidence evidence = result.getEvidence().get(0);
    assertThat(evidence.getSourceType()).isEqualTo(RetrievalService.SOURCE_TEMPLATE);
    assertThat(evidence.getSourceSnapshot()).isEqualTo("计算机_0.4#组成_0.3");
    // 模板没有独立主键：用「真实 question.id + 模板内容指纹」定位，不能编造主键。
    assertThat(evidence.getSourceId()).startsWith("11#").isNotEqualTo("11");
    assertThat(evidence.getScore()).isCloseTo(0.7d, within(1e-9));
  }

  @Test
  @DisplayName("模板与图谱同时命中：直答由图谱承担，答非所问的模板证据被过滤")
  void graphAnswerWinsOverTemplateWhenBothHit() {
    terms("软件工程", "开设");
    when(weChatReplyMapper.findActiveTemplates(anyInt()))
        .thenReturn(List.of(template(2, "软件_0.4#工程_0.4")));
    when(weChatReplyMapper.findActiveQuestionById(2))
        .thenReturn(question(2, "什么是软件工程", "软件工程是一门学科", "1"));
    when(graphEvidenceService.retrieve(anyList(), anyString())).thenReturn(
        List.of(graphEvidence("bid:3|rel:5:abc:3|bid:6", "计算机学院的开设是软件工程")));

    RetrievalResult result = retrievalService.retrieve("谁开设了软件工程");

    assertThat(result.hasDirectAnswer()).isTrue();
    assertThat(result.getAnswerSourceType()).isEqualTo(RetrievalService.SOURCE_GRAPH);
    assertThat(result.getDirectAnswer()).isEqualTo("计算机学院的开设是软件工程");
    // 模板绑定的问法是「什么是软件工程」（概念），而本轮问的是「开设」：
    // 属于不同方面，模板证据按规则被过滤，只留图谱事实。
    assertThat(result.getEvidence()).extracting(Evidence::getSourceType)
        .contains(RetrievalService.SOURCE_GRAPH)
        .doesNotContain(RetrievalService.SOURCE_TEMPLATE);
  }

  @Test
  @DisplayName("图谱正常命中：证据来源含真实 bid 与关系标识")
  void graphHitProducesEvidenceWithRealIdentifiers() {
    terms("张三", "职称");
    when(graphEvidenceService.retrieve(anyList(), anyString())).thenReturn(
        List.of(graphEvidence("bid:1|rel:4:abc:0|bid:2", "张三的职称是教授")));

    RetrievalResult result = retrievalService.retrieve(QUESTION);

    assertThat(result.hasDirectAnswer()).isTrue();
    assertThat(result.getAnswerSourceType()).isEqualTo(RetrievalService.SOURCE_GRAPH);
    assertThat(result.getDirectAnswer()).isEqualTo("张三的职称是教授");
    Evidence evidence = result.getEvidence().get(0);
    assertThat(evidence.getSourceId()).contains("bid:1").contains("rel:4:abc:0");
    // 图谱没有召回分数，必须留空，不能伪造成正确率。
    assertThat(evidence.getScore()).isNull();
  }

  @Test
  @DisplayName("说法召回：图谱检索收到补出的关系词「所属」，模板打分口径不受影响")
  @SuppressWarnings("unchecked")
  void relationHintIsPassedToGraphOnly() {
    // 「在」被归一化当停用词丢弃，靠整句问位短语补出「所属」。
    terms("张三", "学院");
    String followUp = "张三在哪个学院";
    when(graphEvidenceService.retrieve(anyList(), anyString())).thenReturn(
        List.of(graphEvidence("bid:1|rel:6:def:0|bid:3", "张三的所属是计算机学院")));

    RetrievalResult result = retrievalService.retrieve(followUp);

    ArgumentCaptor<List<String>> graphTerms = ArgumentCaptor.forClass(List.class);
    verify(graphEvidenceService).retrieve(graphTerms.capture(), eq(followUp));
    assertThat(graphTerms.getValue()).contains("张三", "学院", "所属");

    assertThat(result.hasDirectAnswer()).isTrue();
    assertThat(result.getDirectAnswer()).isEqualTo("张三的所属是计算机学院");
  }

  @Test
  @DisplayName("FAQ 成功但图谱失败：仍正常返回答案，图谱状态记 FAILED")
  void faqHitSurvivesGraphFailure() {
    terms("计算机", "组成");
    when(weChatReplyMapper.findActiveQuestionByExact(QUESTION))
        .thenReturn(question(5, QUESTION, "计算机由硬件和软件组成", "1"));
    when(graphEvidenceService.retrieve(anyList(), anyString()))
        .thenThrow(new ServiceUnavailableException("neo4j down"));

    RetrievalResult result = retrievalService.retrieve(QUESTION);

    assertThat(result.hasDirectAnswer()).isTrue();
    assertThat(result.isAnySourceFailed()).isTrue();
    assertThat(source(result, RetrievalService.SOURCE_GRAPH).getStatus())
        .isEqualTo(SourceStatus.FAILED);
    assertThat(source(result, RetrievalService.SOURCE_FAQ).getStatus())
        .isEqualTo(SourceStatus.OK);
  }

  @Test
  @DisplayName("所有来源都没有知识：全部 EMPTY，且没有任何来源 FAILED")
  void allSourcesEmptyMeansNoAnswer() {
    terms("无关问题");

    RetrievalResult result = retrievalService.retrieve("无关问题");

    assertThat(result.hasDirectAnswer()).isFalse();
    assertThat(result.isAnySourceFailed()).isFalse();
    assertThat(result.getSources()).extracting(RetrievalSource::getStatus)
        .containsOnly(SourceStatus.EMPTY);
  }

  @Test
  @DisplayName("所有来源都查询失败：全部 FAILED，不得伪装成「无知识」")
  void allSourcesFailedIsRecorded() {
    terms("计算机");
    when(weChatReplyMapper.findActiveQuestionByExact(QUESTION))
        .thenThrow(new IllegalStateException("db down"));
    when(weChatReplyMapper.findActiveTemplates(anyInt()))
        .thenThrow(new IllegalStateException("db down"));
    when(graphEvidenceService.retrieve(anyList(), anyString()))
        .thenThrow(new ServiceUnavailableException("neo4j down"));

    RetrievalResult result = retrievalService.retrieve(QUESTION);

    assertThat(result.hasDirectAnswer()).isFalse();
    assertThat(result.isAnySourceFailed()).isTrue();
    assertThat(result.failedSourceTypes())
        .contains(RetrievalService.SOURCE_FAQ, RetrievalService.SOURCE_TEMPLATE,
            RetrievalService.SOURCE_GRAPH);
    assertThat(source(result, RetrievalService.SOURCE_FAQ).getStatus())
        .isEqualTo(SourceStatus.FAILED);
  }

  @Test
  @DisplayName("分词不可用：模板与图谱记 FAILED，FAQ 精确匹配仍然可用")
  void tokenizerFailureKeepsFaqAvailable() {
    when(tokenizerService.segment(anyString())).thenThrow(new IllegalStateException("hanlp"));
    when(weChatReplyMapper.findActiveQuestionByExact(QUESTION))
        .thenReturn(question(8, QUESTION, "计算机由硬件和软件组成", "1"));

    RetrievalResult result = retrievalService.retrieve(QUESTION);

    assertThat(result.hasDirectAnswer()).isTrue();
    assertThat(source(result, RetrievalService.SOURCE_TEMPLATE).getStatus())
        .isEqualTo(SourceStatus.FAILED);
    assertThat(source(result, RetrievalService.SOURCE_GRAPH).getStatus())
        .isEqualTo(SourceStatus.FAILED);
  }

  @Test
  @DisplayName("重复来源去重：同一 sourceId 只保留一条证据")
  void duplicateEvidenceIsDeduplicated() {
    terms("张三", "职称");
    String duplicated = "bid:1|rel:4:abc:0|bid:2";
    when(graphEvidenceService.retrieve(anyList(), anyString())).thenReturn(
        List.of(graphEvidence(duplicated, "张三的职称是教授"),
            graphEvidence(duplicated, "张三的职称是教授")));

    RetrievalResult result = retrievalService.retrieve(QUESTION);

    assertThat(result.getEvidence()).hasSize(1);
  }

  @Test
  @DisplayName("证据数量有上限：超出部分被截断")
  void evidenceListIsBounded() {
    terms("张三", "职称");
    List<Evidence> many = new ArrayList<>();
    for (int i = 1; i <= 20; i++) {
      many.add(graphEvidence("bid:1|rel:r" + i + "|bid:2", "张三的职称是教授" + i));
    }
    when(graphEvidenceService.retrieve(anyList(), anyString())).thenReturn(many);

    RetrievalResult result = retrievalService.retrieve(QUESTION);

    assertThat(result.getEvidence()).hasSize(8);
  }

  @Test
  @DisplayName("检索过程空问题不崩溃：不命中时返回空证据而非 null")
  void blankQuestionReturnsEmptyEvidence() {
    when(tokenizerService.segment(any())).thenReturn(new String[0]);

    RetrievalResult result = retrievalService.retrieve("");

    assertThat(result).isNotNull();
    assertThat(result.getEvidence()).isNotNull().isEmpty();
    assertThat(result.hasDirectAnswer()).isFalse();
  }
}
