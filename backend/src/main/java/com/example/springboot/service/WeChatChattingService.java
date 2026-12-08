package com.example.springboot.service;

import com.example.springboot.dao.WeChatChattingMapper;
import com.example.springboot.entity.Chatting;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class WeChatChattingService {

  @Autowired
  private WeChatChattingMapper weChatChattingMapper;

  /** 单次最多返回的聊天记录条数。 */
  private static final int DEFAULT_LIMIT = 200;

  private static final int MAX_LIMIT = 500;

  // 查看聊天记录（分页，默认最近 200 条）
  public List<Chatting> wechatChatting(String phone) {
    return wechatChatting(phone, DEFAULT_LIMIT, 0);
  }

  public List<Chatting> wechatChatting(String phone, int limit, int offset) {
    int safeLimit = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
    return weChatChattingMapper.wechatChatting(phone, safeLimit, Math.max(0, offset));
  }

  // 添加聊天记录
  public boolean addChatting(String phone, String speaker, String content) {
    Date date = new Date();//获取当前的日期
    SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");//设置日期格式
    String str = df.format(date);
    weChatChattingMapper.addChatting(phone, speaker, content, str);
    return true;
  }

  // 清除历史记录
  public boolean clearHistory(String phone) {
    weChatChattingMapper.clearHistory(phone);
    return true;
  }

}
