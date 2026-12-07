package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.springboot.dao.WeChatReplyMapper;
import com.example.springboot.entity.Question;
import com.example.springboot.entity.QuestionTemplate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.neo4j.driver.Value;
import org.neo4j.driver.exceptions.ServiceUnavailableException;

/**
 * 传统问答链路回归测试（覆盖 BASELINE_AUDIT 中的 N-1/N-2/N-3/N-4/N-5/N-6、F-2、F-4、D-1/D-5）。
 *
 * <p>分词器与图谱全部 Mock，测试只关心「旧链路在异常数据与异常依赖下的行为是否被修好，
 * 且没有改变原有业务语义」。
 */
@ExtendWith(MockitoExtension.class)
class WeChatReplyServiceRegressionTest {

  private static final String QUESTION = "计算机由什么组成";
  private static final String ANSWER = "计算机由硬件系统和软件系统组成";

  @Mock
  private WeChatReplyMapper weChatReplyMapper;

  @Mock
  private TokenizerService tokenizerService;

  private Session session;
  private WeChatReplyService service;

  @BeforeEach
  void setUp() {
    Driver driver = mock(Driver.class);
    session = mock(Session.class);
    Result emptyResult = mock(Result.class);
    lenient().when(emptyResult.hasNext()).thenReturn(false);
    lenient().when(driver.session()).thenReturn(session);
    lenient().when(session.run(anyString(), any(Value.class))).thenReturn(emptyResult);
    service = new WeChatReplyService(weChatReplyMapper, driver, tokenizerService);
    lenient().when(tokenizerService.segment(anyString()))
        .thenReturn(new String[] {"计算机", "组成"});
  }

  private static Question question(int id, String text, String answer, String status) {
    return new Question(id, text, answer, status);
  }

  @Test
  @DisplayName("FAQ 精确命中：返回标准答案（旧语义保持不变）")
  void returnsFaqAnswer() {
    when(weChatReplyMapper.findQue())
        .thenReturn(List.of(question(1, QUESTION, ANSWER, "1")));

    assertThat(service.apart(QUESTION)).isEqualTo(ANSWER);
  }

  @Test
  @DisplayName("FAQ 命中但答案为空：不返回空答案，落到兜底文案（原实现会一路 null 到 NPE）")
  void blankAnswerDoesNotLeakThrough() {
    when(weChatReplyMapper.findQue())
        .thenReturn(List.of(question(1, QUESTION, null, "1")));

    assertThat(service.apart(QUESTION)).isEqualTo(WeChatReplyService.NO_ANSWER);
  }

  @Test
  @DisplayName("模板指向已停用问题：不得被当作命中返回答案")
  void disabledQuestionTemplateIsIgnored() {
    when(weChatReplyMapper.findQueTemp())
        .thenReturn(List.of(new QuestionTemplate(1, "计算机_0.9", QUESTION)));
    when(weChatReplyMapper.findQue())
        .thenReturn(List.of(question(1, QUESTION, ANSWER, "0")));

    assertThat(service.apart(QUESTION)).isEqualTo(WeChatReplyService.NO_ANSWER);
  }

  @Test
  @DisplayName("模板权重格式非法：跳过脏数据，不抛 NumberFormatException")
  void malformedTemplateWeightIsTolerated() {
    when(weChatReplyMapper.findQueTemp())
        .thenReturn(List.of(new QuestionTemplate(1, "计算机_not-a-number", QUESTION)));

    assertThatCode(() -> service.apart(QUESTION)).doesNotThrowAnyException();
    assertThat(service.apart(QUESTION)).isEqualTo(WeChatReplyService.NO_ANSWER);
  }

  @Test
  @DisplayName("图谱不可用：不再中断整轮问答，继续走 FAQ 兜底")
  void graphFailureDoesNotBreakLegacyFlow() {
    when(weChatReplyMapper.findQue())
        .thenReturn(List.of(question(1, QUESTION, ANSWER, "1")));
    when(session.run(anyString(), any(Value.class)))
        .thenThrow(new ServiceUnavailableException("neo4j down"));

    assertThat(service.apart(QUESTION)).isEqualTo(ANSWER);
  }

  @Test
  @DisplayName("完全无命中：返回兜底文案而不是 null（Controller 才不会 NPE）")
  void neverReturnsNull() {
    assertThat(service.apart("一个完全不相关的问题")).isEqualTo(WeChatReplyService.NO_ANSWER);
  }

  @Test
  @DisplayName("空问题：返回兜底文案，不抛异常")
  void emptyQuestionIsSafe() {
    when(tokenizerService.segment("")).thenReturn(new String[0]);

    assertThat(service.apart("")).isEqualTo(WeChatReplyService.NO_ANSWER);
  }

  @Test
  @DisplayName("addSearch 对 null / 空串答案直接跳过，不触发 NPE")
  void addSearchSkipsNullAnswer() {
    assertThatCode(() -> service.addSearch("问题", null)).doesNotThrowAnyException();
    service.addSearch("问题", WeChatReplyService.NO_ANSWER);
    service.addSearch(null, ANSWER);

    verify(weChatReplyMapper, never()).addSearch(any(), any(), any());
  }

  @Test
  @DisplayName("addSearch 对真实答案仍然写热搜（原有业务行为保留）")
  void addSearchWritesForRealAnswer() {
    service.addSearch("问题", ANSWER);

    verify(weChatReplyMapper).addSearch(any(), any(), any());
  }
}
