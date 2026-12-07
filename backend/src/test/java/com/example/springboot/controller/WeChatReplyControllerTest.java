package com.example.springboot.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.springboot.service.WeChatReplyService;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 旧问答入口契约回归：{@code POST /apart} 必须仍然返回裸字符串。
 *
 * <p>小程序首页与历史页直接消费这个返回值，任何「改成结构化对象」的改动都会同时打断两个页面。
 */
@ExtendWith(MockitoExtension.class)
class WeChatReplyControllerTest {

  @Mock
  private WeChatReplyService weChatReplyService;

  @InjectMocks
  private WeChatReplyController weChatReplyController;

  @Test
  @DisplayName("正常提问：返回 String，并写入热搜")
  void returnsPlainString() {
    Map<String, Object> body = new HashMap<>();
    body.put("text", "计算机由什么组成");
    when(weChatReplyService.apart("计算机由什么组成")).thenReturn("计算机由硬件系统和软件系统组成");

    String answer = weChatReplyController.apart(body, null, null);

    assertThat(answer).isInstanceOf(String.class);
    assertThat(answer).isEqualTo("计算机由硬件系统和软件系统组成");
    verify(weChatReplyService).addSearch("计算机由什么组成", "计算机由硬件系统和软件系统组成");
  }

  @Test
  @DisplayName("请求体缺少 text：不再 NPE，按空问题返回兜底文案")
  void missingTextFieldDoesNotThrow() {
    when(weChatReplyService.apart("")).thenReturn(WeChatReplyService.NO_ANSWER);

    String answer = weChatReplyController.apart(new HashMap<>(), null, null);

    assertThat(answer).isEqualTo(WeChatReplyService.NO_ANSWER);
    verify(weChatReplyService).addSearch("", WeChatReplyService.NO_ANSWER);
  }
}
