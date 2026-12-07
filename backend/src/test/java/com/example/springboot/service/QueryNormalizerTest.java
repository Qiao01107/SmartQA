package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 查询归一化与词表对齐单测（M1）。
 *
 * <p>这些用例把「为什么不会误召回」写成可执行的断言：归一化只接受三种可解释的匹配，
 * 不做编辑距离、不做模糊相似度，因此「计算机学院」不会因为包含「计算机」就命中计算机相关问题。
 */
class QueryNormalizerTest {

  private final QueryNormalizer normalizer = new QueryNormalizer();

  @Test
  @DisplayName("归一化：去标点、全角转半角、去空白")
  void normalizeRemovesPunctuationAndWidthDifference() {
    assertThat(normalizer.normalize("计算机由什么组成？")).isEqualTo("计算机由什么组成");
    assertThat(normalizer.normalize("  数据结构 有哪些 ？ ")).isEqualTo("数据结构有哪些");
    assertThat(normalizer.normalize(null)).isEmpty();
  }

  @Test
  @DisplayName("分词归一：丢弃单字停用词与标点，保留真实语义词")
  void termsDropStopwordsAndPunctuation() {
    List<String> terms = normalizer.terms(new String[] {"张三", "的", "职称", "是", "什么", "？"});
    assertThat(terms).containsExactly("张三", "职称", "什么");
  }

  @Test
  @DisplayName("领域同义词归一：只映射到知识库真实用词")
  void domainSynonymsMapToKnowledgeVocabulary() {
    assertThat(normalizer.canonical("属于")).isEqualTo("所属");
    assertThat(normalizer.canonical("包括")).isEqualTo("组成");
    assertThat(normalizer.canonical("职位")).isEqualTo("职称");
    // 不在映射表内的词原样保留，不擅自改写。
    assertThat(normalizer.canonical("天气")).isEqualTo("天气");
  }

  @Test
  @DisplayName("复合词拼接：数据 + 结构 能匹配模板词「数据结构」")
  void joinedSpanMatchesCompoundWord() {
    List<String> terms = List.of("数据", "结构", "有", "哪些");
    assertThat(normalizer.matches("数据结构", terms, Set.of("数据结构", "哪些"))).isTrue();
  }

  @Test
  @DisplayName("复合词拆解：软件工程 能拆成模板词 软件 + 工程")
  void decompositionMatchesSubWords() {
    List<String> terms = List.of("软件工程", "是", "什么", "意思");
    Set<String> vocabulary = Set.of("软件", "工程");
    assertThat(normalizer.matches("软件", terms, vocabulary)).isTrue();
    assertThat(normalizer.matches("工程", terms, vocabulary)).isTrue();
  }

  @Test
  @DisplayName("防误召回：计算机学院 不会被当成模板词「计算机」")
  void compoundWordIsNotPartiallyMatched() {
    List<String> terms = List.of("计算机学院", "有", "哪些", "专业");
    // 模板词表只有「计算机」，没有「学院」：无法完整拆解，因此不匹配。
    assertThat(normalizer.matches("计算机", terms, Set.of("计算机", "组成", "什么"))).isFalse();
  }

  @Test
  @DisplayName("防误召回：无知识的问题不命中任何模板词")
  void unrelatedQuestionMatchesNothing() {
    List<String> terms = normalizer.terms(new String[] {"今天", "天气", "怎么样"});
    Set<String> vocabulary = Set.of("计算机", "组成", "什么", "软件", "工程", "数据结构", "哪些");
    for (String word : vocabulary) {
      assertThat(normalizer.matches(word, terms, vocabulary))
          .as("模板词 %s 不应被天气问题命中", word)
          .isFalse();
    }
  }

  @Test
  @DisplayName("实体候选短语：计算机 + 学院 能拼回图谱节点名「计算机学院」")
  void candidatePhrasesRecoverEntityName() {
    List<String> phrases = normalizer.candidatePhrases(List.of("计算机", "学院", "有", "哪些"));
    assertThat(phrases).contains("计算机学院");
    // 长词优先，保证完整实体名先于局部词被匹配。
    assertThat(phrases.get(0).length()).isGreaterThanOrEqualTo(phrases.get(phrases.size() - 1).length());
  }

  @Test
  @DisplayName("候选短语数量有上限，避免长问题放大查询")
  void candidatePhrasesAreBounded() {
    String[] tokens = new String[30];
    for (int i = 0; i < tokens.length; i++) {
      tokens[i] = "词" + i;
    }
    assertThat(normalizer.candidatePhrases(normalizer.terms(tokens)))
        .hasSizeLessThanOrEqualTo(QueryNormalizer.MAX_TERMS);
  }

  @Test
  @DisplayName("说法召回：问位短语补出真实关系类型「所属」")
  void relationHintsRecoverAffiliationFromPhrase() {
    // 「在」是单字停用词，词级同义词表看不到它，只能按整句短语补。
    assertThat(normalizer.relationHints("他在哪个学院")).containsExactly("所属");
    assertThat(normalizer.relationHints("他在什么学院")).containsExactly("所属");
    assertThat(normalizer.relationHints("张三在哪")).containsExactly("所属");
    // 全角问号、多余空白都不影响识别。
    assertThat(normalizer.relationHints(" 他在哪个学院？ ")).containsExactly("所属");
  }

  @Test
  @DisplayName("说法召回：不为没有关系含义的问题补关系，避免误召回")
  void relationHintsStayEmptyWithoutPhrase() {
    assertThat(normalizer.relationHints("张三的职称是什么")).isEmpty();
    assertThat(normalizer.relationHints("计算机由什么组成")).isEmpty();
    assertThat(normalizer.relationHints(null)).isEmpty();
  }

  @Test
  @DisplayName("说法召回不影响词级归一化输出：terms 里不出现补出的关系词")
  void relationHintsDoNotLeakIntoTerms() {
    List<String> terms = normalizer.terms(new String[] {"他", "在", "哪个", "学院"});
    assertThat(terms).doesNotContain("所属");
    assertThat(normalizer.relationHints("他在哪个学院")).containsExactly("所属");
  }
}
