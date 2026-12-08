package com.example.springboot.service;

import com.example.springboot.config.PasswordEncoderUtil;
import com.example.springboot.dao.WeChatLoginMapper;
import com.example.springboot.entity.WeChatUsers;
import java.text.SimpleDateFormat;
import java.util.Date;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
public class WeChatLoginService {

  @Autowired
  private WeChatLoginMapper weChatLoginMapper;

  @Autowired
  private PasswordEncoderUtil passwordEncoderUtil;

  /**
   * 登录：用 BCrypt 校验密码。
   *
   * <p>按手机号主键查询单行（不再 {@code SELECT *} 全表后在内存里比对）：
   * 用户量增长后，全表扫描会让每次登录都变成 O(N) 的数据库与内存开销。
   *
   * @return 0 正常；1 被禁用；2 手机号或密码错误
   */
  public int wechatLogin(String phone, String password) {
    if (phone == null || password == null) {
      return 2;
    }
    WeChatUsers user = weChatLoginMapper.findByPhone(phone.trim());
    if (user == null || user.getPassword() == null
        || !passwordEncoderUtil.matches(password, user.getPassword())) {
      return 2;
    }
    if ("0".equals(user.getUserStatus())) {
      return 0;
    }
    if ("1".equals(user.getUserStatus())) {
      return 1;
    }
    return 2;
  }

  /** 按手机号查询小程序用户（登录成功后回填用户信息、以及数据归属校验时使用）。 */
  public WeChatUsers findByPhone(String phone) {
    if (phone == null || phone.trim().isEmpty()) {
      return null;
    }
    return weChatLoginMapper.findByPhone(phone.trim());
  }

  /**
   * 注册：密码以 BCrypt 哈希落库。
   *
   * <p>手机号是主键：并发注册同一号码时，后到者会触发 {@link DuplicateKeyException}，
   * 这里统一返回 false（「手机号已存在」），而不是把 500 抛给客户端。
   */
  public boolean register(String wechatName, String phone, String profile_picture,
      String password) {
    String safePhone = phone == null ? "" : phone.trim();
    if (safePhone.isEmpty()) {
      return false;
    }
    if (weChatLoginMapper.findByPhone(safePhone) != null) {
      return false;
    }
    Date date = new Date();
    SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
    String str = df.format(date);
    try {
      weChatLoginMapper.register(wechatName, safePhone, str, profile_picture,
          passwordEncoderUtil.encode(password));
      return true;
    } catch (DuplicateKeyException e) {
      // 并发注册：主键冲突说明另一个请求已成功，语义仍是「手机号已存在」。
      return false;
    }
  }

  // 修改密码：校验旧密码（BCrypt），新密码哈希落库
  public boolean wechatChangePassword(String phone, String oldPassword, String newPassword) {
    if (phone == null || oldPassword == null) {
      return false;
    }
    WeChatUsers user = weChatLoginMapper.findByPhone(phone.trim());
    if (user == null || user.getPassword() == null
        || !passwordEncoderUtil.matches(oldPassword, user.getPassword())) {
      return false;
    }
    weChatLoginMapper.wechatChangePassword(phone.trim(),
        passwordEncoderUtil.encode(newPassword));
    return true;
  }

}
