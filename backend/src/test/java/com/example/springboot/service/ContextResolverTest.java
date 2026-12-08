package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.springboot.dto.ResolvedQuestion;
import com.example.springboot.entity.QaMessage;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 指代消解与上下文裁剪单测（M2）。
 *
 * <p>核心断言：只在「代词」或「完全没有内容词」时才改写；问题自带主题时绝不覆盖。
 */
class ContextResolverTest {

  private final ContextResolver resolver = new ContextResolver(
      new TokenizerService("hanlp-data/fuzzyWords.txt"), new QueryNormalizer());

  private static QaMessage user(String question) {
    QaMessage message = new QaMessage();
    message.setRole(QaMessage.ROLE_USER);
    message.setOriginalQuestion(question);
    message.setResolvedQuestion(question);
    return message;
  }

  private static QaMessage assistant(String answer) {
    QaMessage message = new QaMessage();
    message.setRole(QaMessage.ROLE_ASSISTANT);
    message.setAnswer(answer);
    return message;
  }

  @Test
  @DisplayName("无历史：原样返回，不改写")
  void noHistoryKeepsQuestion() {
    ResolvedQuestion resolved = resolver.resolve("他是什么职称", List.of());
    assertThat(resolved.isApplied()).isFalse();
    assertThat(resolved.getResolved()).isEqualTo("他是什么职称");
    assertThat(resolved.getReason()).isEqualTo(ResolvedQuestion.REASON_NONE);
  }

  @Test
  @DisplayName("代词替换：他 → 上一轮主题「张三」")
  void resolvesPronounToPreviousTopic() {
    List<QaMessage> history = List.of(user("张三的职称是什么"), assistant("张三的职称是教授"));

    ResolvedQuestion resolved = resolver.resolve("他所属什么学院", history);

    assertThat(resolved.isApplied()).isTrue();
    assertThat(resolved.getReason()).isEqualTo(ResolvedQuestion.REASON_PRONOUN);
    assertThat(resolved.getResolved()).contains("张三").doesNotContain("他");
    assertThat(resolved.getOriginal()).isEqualTo("他所属什么学院");
  }

  @Test
  @DisplayName("省略补全：只有「为什么」时补上主题")
  void completesEllipticalQuestion() {
    List<QaMessage> history = List.of(user("张三的职称是什么"), assistant("张三的职称是教授"));

    ResolvedQuestion resolved = resolver.resolve("为什么", history);

    assertThat(resolved.isApplied()).isTrue();
    assertThat(resolved.getReason()).isEqualTo(ResolvedQuestion.REASON_ELLIPTICAL);
    assertThat(resolved.getResolved()).contains("张三");
  }

  @Test
  @DisplayName("问题自带主题：即使很短也不覆盖（那软件工程呢）")
  void keepsOwnTopic() {
    List<QaMessage> history = List.of(user("计算机由什么组成"), assistant("计算机由硬件系统和软件系统组成"));

    ResolvedQuestion resolved = resolver.resolve("那软件工程呢", history);

    assertThat(resolved.isApplied()).isFalse();
    assertThat(resolved.getResolved()).isEqualTo("那软件工程呢");
  }

  @Test
  @DisplayName("固定搭配不是代词：应该 / 其他 / 其中 不被改写")
  void doesNotRewritePronounInsideCompoundWords() {
    List<QaMessage> history = List.of(user("软件工程的定义是什么"), assistant("软件工程是研究软件的学科"));

    assertThat(resolver.resolve("应该怎么理解软件工程", history).isApplied()).isFalse();
    assertThat(resolver.resolve("其他软件工程课程有哪些", history).isApplied()).isFalse();
    assertThat(resolver.resolve("其中软件工程的部分是什么", history).isApplied()).isFalse();
  }

  @Test
  @DisplayName("代词只替换独立成词的那一处，不做全量替换")
  void replacesOnlyStandalonePronoun() {
    List<QaMessage> history = List.of(user("软件工程的定义是什么"), assistant("软件工程是研究软件的学科"));

    ResolvedQuestion resolved = resolver.resolve("它和其他学科的关系", history);

    assertThat(resolved.isApplied()).isTrue();
    assertThat(resolved.getResolved()).startsWith("软件工程");
    // 「其他」必须保持原样，不能被改写成「软件工程他」。
    assertThat(resolved.getResolved()).contains("其他");
  }

  @Test
  @DisplayName("上下文裁剪：条数不超过上限，且保留最近的")
  void trimsContextByCount() {
    List<QaMessage> history = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      history.add(user("问题" + i));
      history.add(assistant("回答" + i));
    }

    List<QaMessage> trimmed = resolver.trim(history);

    assertThat(trimmed).hasSizeLessThanOrEqualTo(ContextResolver.MAX_CONTEXT_MESSAGES);
    // 保留的是最近的对话：最后一条 USER 问题必须是「问题19」。
    assertThat(trimmed).filteredOn(item -> QaMessage.ROLE_USER.equals(item.getRole()))
        .extracting(QaMessage::getOriginalQuestion)
        .last()
        .isEqualTo("问题19");
  }

  @Test
  @DisplayName("上下文裁剪：字数不超过上限")
  void trimsContextByChars() {
    String longAnswer = "答".repeat(500);
    List<QaMessage> history = List.of(user("问题一"), assistant(longAnswer), user("问题二"),
        assistant(longAnswer), user("问题三"), assistant(longAnswer));

    List<QaMessage> trimmed = resolver.trim(history);

    int chars = trimmed.stream()
        .mapToInt(item -> (item.getOriginalQuestion() == null ? 0
            : item.getOriginalQuestion().length())
            + (item.getAnswer() == null ? 0 : item.getAnswer().length()))
        .sum();
    assertThat(chars).isLessThanOrEqualTo(ContextResolver.MAX_CONTEXT_CHARS);
  }
}
