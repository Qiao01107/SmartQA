package com.example.springboot.dao;

import com.example.springboot.entity.Question;
import com.example.springboot.entity.QuestionTemplate;
import com.example.springboot.entity.SearchTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface WeChatReplyMapper {

  void addSearch(@Param("question") String question,@Param("searchTime") String searchTime ,@Param("reply")String reply);

  List<Question> findQue();

  List<QuestionTemplate> findQueTemp();

  List<SearchTime> findSearchTime();

  // ============================================================
  // 第二阶段新增：统一问答检索专用查询
  // ------------------------------------------------------------
  // 旧方法（findQue / findQueTemp）整表读取，被传统问答的 queTwo / queThree 共用，
  // 保持原样不动；下面三个方法只服务于新链路，统一带 questionStatus 过滤与 LIMIT，
  // 保证「只返回当前有效知识」且不把停用/空答案记录当作命中。
  // ============================================================

  /** 按标准问法精确匹配一条<b>有效</b>（启用且答案非空）的 FAQ。 */
  Question findActiveQuestionByExact(@Param("question") String question);

  /** 按 id 取一条有效 FAQ，供模板命中后取答案。 */
  Question findActiveQuestionById(@Param("id") int id);

  /** 取模板候选（仅包含指向有效 FAQ 的模板），带上限。 */
  List<QuestionTemplate> findActiveTemplates(@Param("limit") int limit);

}
