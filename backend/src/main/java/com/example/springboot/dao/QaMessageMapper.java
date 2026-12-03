package com.example.springboot.dao;

import com.example.springboot.entity.QaMessage;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 会话消息 Mapper（M2）。
 *
 * <p>{@code (session_id, request_id, role)} 上有唯一索引：
 * 重复提交同一 requestId 时，第二次插入会抛 DuplicateKeyException，
 * 服务层据此返回首次结果，绝不重复保存。
 */
@Mapper
public interface QaMessageMapper {

  /** 写入一条消息。 */
  int insert(QaMessage message);

  /** 按 requestId 取助手消息（幂等回放用）。 */
  QaMessage findAssistantByRequest(@Param("sessionId") String sessionId,
      @Param("requestId") String requestId);

  /** 按 requestId 取用户消息。 */
  QaMessage findUserByRequest(@Param("sessionId") String sessionId,
      @Param("requestId") String requestId);

  /** 取指定上下文代次内最近的消息（倒序，最多 limit 条）。 */
  List<QaMessage> findRecent(@Param("sessionId") String sessionId,
      @Param("contextEpoch") int contextEpoch, @Param("limit") int limit);

  /** 取会话全部消息（正序，最多 limit 条）。 */
  List<QaMessage> findAll(@Param("sessionId") String sessionId, @Param("limit") int limit);

  /** 统计会话消息总数（用于轮次计算与审计）。 */
  int countBySession(@Param("sessionId") String sessionId);
}
