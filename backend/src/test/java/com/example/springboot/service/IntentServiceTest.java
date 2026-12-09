package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 意图识别单测。
 *
 * <p>核心约束：意图只看问法，**不因图谱缺某个方面就判定「没问方面」**——
 * 否则图谱缺「特点」时，「软件工程的特点」会被当成泛问，又退回定义答案。
 */
class IntentServiceTest {

  private final IntentService intentService = new IntentService(new QueryNormalizer());

  @Test
  @DisplayName("问题里直接出现方面名：命中该方面")
  void detectsFacetNamedInQuestion() {
    assertThat(intentService.detectFacet("软件工程的概念")).isEqualTo("概念");
    assertThat(intentService.detectFacet("计算机学院的开设")).isEqualTo("开设");
  }

  @Test
  @DisplayName("方面优先于泛问：问「特点」不会被「是什么」判成概念问题")
  void specificFacetBeatsGenericCue() {
    assertThat(intentService.detectFacet("软件工程的特点是什么")).isEqualTo("特点");
    assertThat(intentService.detectFacet("软件工程的特性是什么")).isEqualTo("特点");
    assertThat(intentService.detectFacet("什么是软件工程")).isEqualTo("概念");
  }

  @Test
  @DisplayName("近义问法归到同一方面")
  void mapsSynonymsToSameFacet() {
    assertThat(intentService.detectFacet("软件工程归到哪个学院")).isEqualTo("所属");
    assertThat(intentService.detectFacet("计算机学院包含哪些课程")).isEqualTo("开设");
    assertThat(intentService.detectFacet("计算机由什么组成")).isEqualTo("组成");
    assertThat(intentService.detectFacet("软件工程有什么价值")).isEqualTo("作用");
  }

  @Test
  @DisplayName("没有明显方面指向：返回 null，保持原有词匹配行为")
  void returnsNullWhenNoFacetCue() {
    assertThat(intentService.detectFacet("软件工程")).isNull();
    assertThat(intentService.detectFacet("张三的职称")).isNull();
    assertThat(intentService.detectFacet("")).isNull();
    assertThat(intentService.detectFacet(null)).isNull();
  }
}
