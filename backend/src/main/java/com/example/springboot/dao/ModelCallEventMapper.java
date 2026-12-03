package com.example.springboot.dao;

import com.example.springboot.entity.ModelCallEvent;
import org.apache.ibatis.annotations.Mapper;

/** 模型调用事件 Mapper（M4）。 */
@Mapper
public interface ModelCallEventMapper {

  /** 写入一条脱敏调用事件。 */
  int insert(ModelCallEvent event);
}
