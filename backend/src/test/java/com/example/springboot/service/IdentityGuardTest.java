package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 身份类问题启发式识别的回归用例。 */
class IdentityGuardTest {

  @Test
  @DisplayName("常见姓名 + 身份属性：识别为身份类问题")
  void detectsPersonIdentityQuestion() {
    assertThat(IdentityGuard.detect("张三的职称是什么")).contains("张三");
    assertThat(IdentityGuard.detect("李四的工号是多少")).contains("李四");
    assertThat(IdentityGuard.detect("欧阳修的职务是什么")).contains("欧阳修");
  }

  @Test
  @DisplayName("通用知识问题不误判：领域名词不是人名")
  void doesNotFlagGeneralKnowledge() {
    assertThat(IdentityGuard.detect("软件工程的定义是什么")).isEmpty();
    assertThat(IdentityGuard.detect("计算机由什么组成")).isEmpty();
    assertThat(IdentityGuard.detect("数据结构有哪些类型")).isEmpty();
    assertThat(IdentityGuard.detect("什么是职称")).isEmpty();
    assertThat(IdentityGuard.detect("计算机学院的院长是谁")).isEmpty();
  }

  @Test
  @DisplayName("没有人名或没有身份属性：不触发")
  void requiresBothNameAndAttribute() {
    assertThat(IdentityGuard.detect("张三提出了什么理论")).isEmpty();
    assertThat(IdentityGuard.detect("这个学院的电话是多少")).isEmpty();
    assertThat(IdentityGuard.detect("")).isEmpty();
    assertThat(IdentityGuard.detect(null)).isEmpty();
  }
}
