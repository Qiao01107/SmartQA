package com.example.springboot.service;

import com.example.springboot.dao.WeChatCollectibleMapper;
import com.example.springboot.entity.UserCollectible;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class WeChatCollectibleService {

  @Autowired
  private WeChatCollectibleMapper weChatCollectibleMapper;

  /** 单次最多返回的收藏条数，避免数据增长后响应体线性膨胀。 */
  private static final int DEFAULT_LIMIT = 200;

  private static final int MAX_LIMIT = 500;

  // 查看收藏（分页，默认最近 200 条）
  public List<UserCollectible> collectible(String phone) {
    return collectible(phone, DEFAULT_LIMIT, 0);
  }

  public List<UserCollectible> collectible(String phone, int limit, int offset) {
    int safeLimit = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
    return weChatCollectibleMapper.collectible(phone, safeLimit, Math.max(0, offset));
  }

  // 判断收藏
  public boolean getCollectible(String phone, String question, String reply) {
    return weChatCollectibleMapper.findOne(phone, question, reply) != null;
  }

  // 添加收藏
  public boolean addCollectible(String phone, String question, String reply) {
    Date date = new Date();//获取当前的日期
    SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");//设置日期格式
    String str = df.format(date);
    weChatCollectibleMapper.addCollectible(phone, question, reply, str);
    return true;
  }

  // 取消收藏
  public boolean removeCollectible(String phone, String question, String reply) {
    weChatCollectibleMapper.removeCollectible(phone, question, reply);
    return true;
  }

}
