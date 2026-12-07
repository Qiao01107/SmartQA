package com.example.springboot.eval;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.springboot.config.AdminInitializer;
import com.example.springboot.dto.Evidence;
import com.example.springboot.dto.EvidenceAssessment;
import com.example.springboot.dto.EvidenceDecision;
import com.example.springboot.dto.RetrievalResult;
import com.example.springboot.dto.RetrievalSource;
import com.example.springboot.service.EvidenceGateService;
import com.example.springboot.service.RetrievalService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * RAG 召回评估（18 题：8 标准 / 6 改写 / 4 无证据）。
 *
 * <p><b>为什么会跳过</b>：本评估必须连真实 MySQL（smartques）与 Neo4j，凭据只来自环境变量。
 * 未显式开启时整类跳过，绝不用编造数据冒充「真实召回测试通过」。
 * 真实执行方式（在后端目录，凭据由部署环境提供）：
 *
 * <pre>
 *   SMARTQA_RAG_EVAL=true mvn test -Dtest=RagRecallEvaluationTest
 *   # 结果写入 backend/target/rag-eval/results.csv 与 summary.txt
 * </pre>
 *
 * <p>评估只读：不写知识库、不调用模型、不产生问答记录；管理员初始化器在评测上下文中被替换为空实现，
 * 避免任何业务写入。
 *
 * <p>断言只覆盖「结构性不变量」（证据 ID 非空、去重、数量不超上限、accepted 来自本次检索），
 * 召回质量本身以 results.csv / summary.txt 如实呈现，不为了「跑绿」而放宽。
 */
@EnabledIfEnvironmentVariable(named = "SMARTQA_RAG_EVAL", matches = "true")
@SpringBootTest
class RagRecallEvaluationTest {

  private static final Path OUTPUT_DIR = Path.of("target", "rag-eval");

  /** 评测期间禁止初始化管理员（会写 web_user 表）。 */
  @MockitoBean
  private AdminInitializer adminInitializer;

  @Autowired
  private RetrievalService retrievalService;

  @Autowired
  private EvidenceGateService evidenceGateService;

  @Test
  @DisplayName("执行 18 题召回评估并输出实际结果")
  void runRecallEvaluation() throws IOException {
    List<EvalCase> cases = loadCases();
    assertThat(cases).hasSize(18);

    List<EvalOutcome> outcomes = new ArrayList<>();
    for (EvalCase testCase : cases) {
      RetrievalResult retrieved = retrievalService.retrieve(testCase.question());
      EvidenceAssessment assessment = evidenceGateService.assess(retrieved);
      EvalOutcome outcome = judge(testCase, retrieved, assessment);
      outcomes.add(outcome);
      assertStructuralInvariants(retrieved, assessment);
    }

    Files.createDirectories(OUTPUT_DIR);
    writeResults(outcomes);
    String summary = summarize(outcomes);
    Files.writeString(OUTPUT_DIR.resolve("summary.txt"), summary, StandardCharsets.UTF_8);
    System.out.println(summary);
  }

  /** 结构性不变量：任何一条都不能因为「数据不同」而放宽。 */
  private void assertStructuralInvariants(RetrievalResult retrieved,
      EvidenceAssessment assessment) {
    Set<String> ids = new HashSet<>();
    for (Evidence evidence : retrieved.getEvidence()) {
      assertThat(evidence.getEvidenceId()).isNotBlank();
      assertThat(evidence.getSourceId()).isNotBlank();
      assertThat(ids.add(evidence.getEvidenceId())).isTrue();
    }
    assertThat(retrieved.getEvidence().size()).isLessThanOrEqualTo(8);
    assertThat(ids).containsAll(assessment.getAcceptedEvidenceIds());
  }

  private EvalOutcome judge(EvalCase testCase, RetrievalResult retrieved,
      EvidenceAssessment assessment) {
    List<String> evidenceIds = retrieved.getEvidence().stream().map(Evidence::getEvidenceId)
        .toList();
    List<String> sourceIds = retrieved.getEvidence().stream().map(Evidence::getSourceId).toList();
    List<String> sourceStatus = retrieved.getSources().stream()
        .map(item -> item.getSourceType() + ":" + item.getStatus()).toList();
    String actualSource = retrieved.getAnswerSourceType() == null ? "" : retrieved.getAnswerSourceType();
    boolean direct = retrieved.hasDirectAnswer();
    boolean keywordFound = keywordFound(testCase.expectedKeyword(), retrieved);

    String verdict;
    if ("NO_EVIDENCE".equals(testCase.category())) {
      // 无证据题：唯一正确行为是「不召回、不生成」。
      boolean insufficient = assessment.getDecision() == EvidenceDecision.INSUFFICIENT
          && retrieved.getEvidence().isEmpty();
      verdict = insufficient ? "CORRECT_INSUFFICIENT" : "FALSE_RECALL";
    } else if (testCase.expectedSource().isEmpty()) {
      // 预期漏检题：知识存在但词法匹配覆盖不到，如实记录实际行为（命中反而记 UNEXPECTED_HIT）。
      verdict = direct ? "UNEXPECTED_HIT" : "MISS_RECALL";
    } else {
      // 命中判定：来源属于期望集合（同一知识可由 FAQ 或模板召回）+ 答案含期望关键词。
      boolean sourceOk = List.of(testCase.expectedSource().split("\\|"))
          .contains(actualSource);
      verdict = direct && sourceOk && keywordFound ? "HIT" : "MISS";
    }

    return new EvalOutcome(testCase, actualSource, assessment.getDecision().name(), direct,
        retrieved.getEvidence().size(), evidenceIds, sourceIds, keywordFound, sourceStatus,
        verdict, retrieved.getDirectAnswer());
  }

  private boolean keywordFound(String keyword, RetrievalResult retrieved) {
    if (keyword == null || keyword.isBlank()) {
      return true;
    }
    if (retrieved.getDirectAnswer() != null && retrieved.getDirectAnswer().contains(keyword)) {
      return true;
    }
    return retrieved.getEvidence().stream()
        .anyMatch(item -> item.getContent() != null && item.getContent().contains(keyword));
  }

  private List<EvalCase> loadCases() throws IOException {
    List<String> lines = Files.readAllLines(
        new ClassPathResource("rag-eval/questions.csv").getFile().toPath(), StandardCharsets.UTF_8);
    List<EvalCase> cases = new ArrayList<>();
    for (int i = 1; i < lines.size(); i++) {
      String line = lines.get(i).trim();
      if (line.isEmpty()) {
        continue;
      }
      String[] parts = line.split(",", -1);
      assertThat(parts).as("题集行格式错误，行号=%s", i + 1).hasSize(7);
      cases.add(new EvalCase(parts[0].trim(), parts[1].trim(), parts[2].trim(), parts[3].trim(),
          parts[4].trim(), parts[5].trim(), parts[6].trim()));
    }
    return cases;
  }

  private void writeResults(List<EvalOutcome> outcomes) throws IOException {
    List<String> lines = new ArrayList<>();
    lines.add("id,category,question,expected_source,actual_source,expected_decision,actual_decision,"
        + "direct_answer_present,evidence_count,evidence_ids,source_ids,keyword_found,"
        + "source_status,verdict,answer,note");
    for (EvalOutcome outcome : outcomes) {
      EvalCase testCase = outcome.testCase();
      lines.add(String.join(",",
          testCase.id(), testCase.category(), testCase.question(), testCase.expectedSource(),
          outcome.actualSource(), testCase.expectedDecision(), outcome.actualDecision(),
          String.valueOf(outcome.directAnswerPresent()), String.valueOf(outcome.evidenceCount()),
          String.join("|", outcome.evidenceIds()), String.join("|", outcome.sourceIds()),
          String.valueOf(outcome.keywordFound()), String.join("|", outcome.sourceStatus()),
          outcome.verdict(), escape(outcome.answer()), testCase.note()));
    }
    Files.write(OUTPUT_DIR.resolve("results.csv"), lines, StandardCharsets.UTF_8);
  }

  private String summarize(List<EvalOutcome> outcomes) {
    long standardTotal = outcomes.stream().filter(o -> "STANDARD".equals(o.testCase().category()))
        .count();
    long standardHit = outcomes.stream()
        .filter(o -> "STANDARD".equals(o.testCase().category()) && "HIT".equals(o.verdict()))
        .count();
    long rewriteTotal = outcomes.stream().filter(o -> "REWRITE".equals(o.testCase().category()))
        .count();
    long rewriteHit = outcomes.stream()
        .filter(o -> "REWRITE".equals(o.testCase().category()) && "HIT".equals(o.verdict()))
        .count();
    long noEvidenceTotal = outcomes.stream()
        .filter(o -> "NO_EVIDENCE".equals(o.testCase().category())).count();
    long falseRecall = outcomes.stream().filter(o -> "FALSE_RECALL".equals(o.verdict())).count();
    long correctInsufficient = outcomes.stream()
        .filter(o -> "CORRECT_INSUFFICIENT".equals(o.verdict())).count();
    long expectedMiss = outcomes.stream().filter(o -> "MISS_RECALL".equals(o.verdict())).count();
    long unexpectedHit = outcomes.stream().filter(o -> "UNEXPECTED_HIT".equals(o.verdict()))
        .count();

    // 统计口径修正（M1）：一律按「实际返回的 Evidence 记录」计数，不按题目数、不跨题去重。
    // - totalEvidenceRecords：本次评估实际返回的证据记录总数；
    // - distinctEvidenceRecords：逐题内部去重后的证据记录数（同一题重复返回才算重复）；
    // - blankSourceIdRecords：sourceId 为空的证据记录数（必须为 0 才算可追溯）；
    // - casesWithEvidence：真正返回过证据的题目数（无证据题不参与可追溯率分母）。
    long totalEvidenceRecords = outcomes.stream().mapToLong(EvalOutcome::evidenceCount).sum();
    long distinctEvidenceRecords = outcomes.stream()
        .mapToLong(o -> o.evidenceIds().stream().distinct().count()).sum();
    long blankSourceIdRecords = outcomes.stream()
        .flatMap(o -> o.sourceIds().stream())
        .filter(id -> id == null || id.isBlank())
        .count();
    long casesWithEvidence = outcomes.stream().filter(o -> o.evidenceCount() > 0).count();
    long traceableCases = outcomes.stream()
        .filter(o -> o.evidenceCount() > 0)
        .filter(o -> o.sourceIds().stream().noneMatch(id -> id == null || id.isBlank()))
        .count();

    StringBuilder builder = new StringBuilder();
    builder.append("===== RAG 召回评估结果（M1 重测）=====\n");
    builder.append("总题数: ").append(outcomes.size()).append('\n');
    builder.append("标准问题命中: ").append(standardHit).append('/').append(standardTotal)
        .append("（").append(rate(standardHit, standardTotal)).append("）\n");
    builder.append("改写问题命中: ").append(rewriteHit).append('/').append(rewriteTotal)
        .append("（").append(rate(rewriteHit, rewriteTotal)).append("）\n");
    builder.append("无证据题目正确返回 INSUFFICIENT: ").append(correctInsufficient).append('/')
        .append(noEvidenceTotal).append("（").append(rate(correctInsufficient, noEvidenceTotal))
        .append("）\n");
    builder.append("无证据误召回: ").append(falseRecall).append('/').append(noEvidenceTotal)
        .append("（误召回率 ").append(rate(falseRecall, noEvidenceTotal)).append("）\n");
    builder.append("改写预期漏检（词法限制，已确认）: ").append(expectedMiss).append('\n');
    builder.append("预期漏检但实际命中: ").append(unexpectedHit).append('\n');
    builder.append("--- 证据记录口径（按实际 Evidence 记录统计）---\n");
    builder.append("实际返回证据记录: ").append(totalEvidenceRecords).append(" 条\n");
    builder.append("逐题去重后证据记录: ").append(distinctEvidenceRecords).append(" 条\n");
    builder.append("同题重复证据记录: ").append(totalEvidenceRecords - distinctEvidenceRecords)
        .append(" 条\n");
    builder.append("sourceId 为空的证据记录: ").append(blankSourceIdRecords).append(" 条\n");
    builder.append("有证据且 sourceId 全部可追溯的题数: ").append(traceableCases).append('/')
        .append(casesWithEvidence).append('\n');
    builder.append("单轮证据上限(8)违反次数: ")
        .append(outcomes.stream().filter(o -> o.evidenceCount() > 8).count()).append('\n');
    builder.append("\n--- 逐题结果 ---\n");
    for (EvalOutcome outcome : outcomes) {
      builder.append(outcome.testCase().id()).append(' ')
          .append(outcome.testCase().category()).append(" | ")
          .append(outcome.testCase().question()).append(" | 期望 ")
          .append(outcome.testCase().expectedSource().isEmpty() ? "-"
              : outcome.testCase().expectedSource())
          .append(" 实际 ").append(outcome.actualSource().isEmpty() ? "-" : outcome.actualSource())
          .append(" | 证据 ").append(outcome.evidenceCount()).append(" 条 | ")
          .append(outcome.verdict()).append('\n');
    }
    List<String> failures = outcomes.stream()
        .filter(o -> "MISS".equals(o.verdict()) || "MISS_RECALL".equals(o.verdict())
            || "FALSE_RECALL".equals(o.verdict()))
        .map(o -> o.testCase().id() + " " + o.testCase().question() + "（" + o.verdict() + "）")
        .toList();
    builder.append("\n--- 失败 / 漏检清单 ---\n");
    if (failures.isEmpty()) {
      builder.append("无\n");
    } else {
      failures.forEach(item -> builder.append(item).append('\n'));
    }
    return builder.toString();
  }

  /** 百分比，保留一位小数；分母为 0 时返回 n/a，避免出现 0/0 的假指标。 */
  private String rate(long hit, long total) {
    if (total <= 0) {
      return "n/a";
    }
    return String.format(java.util.Locale.ROOT, "%.1f%%", hit * 100.0 / total);
  }

  private String escape(String text) {
    return text == null ? "" : text.replace("\"", "'").replace(",", "，").replace("\n", " ");
  }

  /** 题集行。 */
  private record EvalCase(String id, String category, String question, String expectedSource,
      String expectedKeyword, String expectedDecision, String note) {
  }

  /** 单题执行结果。 */
  private record EvalOutcome(EvalCase testCase, String actualSource, String actualDecision,
      boolean directAnswerPresent, int evidenceCount, List<String> evidenceIds,
      List<String> sourceIds, boolean keywordFound, List<String> sourceStatus, String verdict,
      String answer) {
  }

  /** 便于人工核对来源状态（未直接使用但保留可读性）。 */
  static String describeSources(List<RetrievalSource> sources) {
    return sources.stream().map(item -> item.getSourceType() + ":" + item.getStatus())
        .reduce((left, right) -> left + "|" + right).orElse("");
  }
}
