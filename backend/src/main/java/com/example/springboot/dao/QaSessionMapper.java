package com.example.springboot.dao;

import com.example.springboot.entity.QaSession;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 会话 Mapper（M2）。
 *
 * <p>所有更新都带 {@code version} 条件（乐观锁）或 {@code owner_id} 条件，
 * 防止并发写覆盖与他人越权写。
 */
@Mapper
public interface QaSessionMapper {

  /** 新建会话。 */
  int insert(QaSession session);

  /** 按 ID 取会话（不做归属校验，归属校验在服务层）。 */
  QaSession findBySessionId(@Param("sessionId") String sessionId);

  /** 取某用户最近活跃的 ACTIVE 会话。 */
  QaSession findActiveByOwner(@Param("ownerId") String ownerId);

  /** 列出某用户的会话（按最近活跃倒序）。 */
  List<QaSession> findByOwner(@Param("ownerId") String ownerId, @Param("limit") int limit);

  /** 列出某用户的会话（分页，按最近活跃倒序）。 */
  List<QaSession> findByOwnerPage(@Param("ownerId") String ownerId, @Param("limit") int limit,
      @Param("offset") int offset);

  /**
   * 取某用户最近创建、且尚未产生任何轮次的 ACTIVE 会话。
   *
   * <p>用于「新建会话」时复用刚创建的空会话，避免用户反复点新建导致空会话无限累积。
   */
  QaSession findRecentEmptyByOwner(@Param("ownerId") String ownerId,
      @Param("since") LocalDateTime since);

  /** 记录一次活跃：轮数 +1、刷新时间、版本 +1（乐观锁）。 */
  int touch(@Param("sessionId") String sessionId, @Param("now") LocalDateTime now,
      @Param("version") int version);

  /** 重置上下文：epoch +1，记录重置时间，不删除任何消息。 */
  int resetContext(@Param("sessionId") String sessionId, @Param("now") LocalDateTime now,
      @Param("version") int version);

  /** 关闭会话。 */
  int close(@Param("sessionId") String sessionId, @Param("now") LocalDateTime now,
      @Param("version") int version);

  /** 仅在标题为空时写入标题（首轮问题摘要）。 */
  int fillTitleIfEmpty(@Param("sessionId") String sessionId, @Param("title") String title);
}
