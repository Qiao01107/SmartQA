package com.example.springboot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 图谱写入的标签/名称校验（Cypher 注入防护）。 */
class Neo4jServiceValidationTest {

  @Test
  @DisplayName("合法标签：汉字、字母、数字、下划线")
  void acceptsSafeLabels() {
    assertThat(Neo4jService.requireLabel("Person")).isEqualTo("Person");
    assertThat(Neo4jService.requireLabel("软件工程")).isEqualTo("软件工程");
    assertThat(Neo4jService.requireLabel("College_2024")).isEqualTo("College_2024");
  }

  @Test
  @DisplayName("注入型标签：反引号/括号/空格/注释符一律拒绝")
  void rejectsInjectionLabels() {
    assertThatThrownBy(() -> Neo4jService.requireLabel("Person`) DETACH DELETE n //"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Neo4jService.requireLabel("Person {x:1}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Neo4jService.requireLabel("Person Relation"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Neo4jService.requireLabel(""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Neo4jService.requireLabel(null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("名称：拒绝空值、超长与控制字符（值本身走参数，不做字符串拼接）")
  void validatesNames() {
    assertThat(Neo4jService.requireName("  张三  ")).isEqualTo("张三");
    assertThatThrownBy(() -> Neo4jService.requireName(""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Neo4jService.requireName("x".repeat(201)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Neo4jService.requireName("a\nb"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
