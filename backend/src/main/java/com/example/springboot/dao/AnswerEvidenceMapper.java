package com.example.springboot.dao;

import com.example.springboot.entity.AnswerEvidence;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 回答证据 Mapper（M2）。 */
@Mapper
public interface AnswerEvidenceMapper {

  /** 批量写入某条回答的证据。 */
  int insertBatch(@Param("items") List<AnswerEvidence> items);

  /** 取某条回答的全部证据（按写入顺序）。 */
  List<AnswerEvidence> findByMessageId(@Param("messageId") Long messageId);
}
