package com.example.springboot.dto;

import com.example.springboot.entity.AnswerEvidence;
import com.example.springboot.entity.QaMessage;
import com.example.springboot.entity.QaSession;
import java.util.List;

/**
 * 一轮会话的准备结果（M2 内部对象，不直接对外）。
 *
 * <p>{@code duplicate} 不为 null 表示该 requestId 已经处理过：
 * 编排层必须直接回放首次结果，<b>不得</b>再次检索或调用模型。
 */
public class TurnContext {

  private final QaSession session;
  private final ResolvedQuestion resolvedQuestion;
  private final List<QaMessage> history;
  private final QaMessage duplicateAssistant;
  private final List<AnswerEvidence> duplicateEvidence;

  public TurnContext(QaSession session, ResolvedQuestion resolvedQuestion, List<QaMessage> history,
      QaMessage duplicateAssistant, List<AnswerEvidence> duplicateEvidence) {
    this.session = session;
    this.resolvedQuestion = resolvedQuestion;
    this.history = history == null ? List.of() : history;
    this.duplicateAssistant = duplicateAssistant;
    this.duplicateEvidence = duplicateEvidence == null ? List.of() : duplicateEvidence;
  }

  /** 命中幂等：返回首次处理结果。 */
  public static TurnContext duplicate(QaSession session, QaMessage assistant,
      List<AnswerEvidence> evidence) {
    return new TurnContext(session, ResolvedQuestion.unchanged(assistant.getResolvedQuestion()),
        List.of(), assistant, evidence);
  }

  public boolean isDuplicate() {
    return duplicateAssistant != null;
  }

  public QaSession getSession() {
    return session;
  }

  public ResolvedQuestion getResolvedQuestion() {
    return resolvedQuestion;
  }

  public List<QaMessage> getHistory() {
    return history;
  }

  public QaMessage getDuplicateAssistant() {
    return duplicateAssistant;
  }

  public List<AnswerEvidence> getDuplicateEvidence() {
    return duplicateEvidence;
  }
}
