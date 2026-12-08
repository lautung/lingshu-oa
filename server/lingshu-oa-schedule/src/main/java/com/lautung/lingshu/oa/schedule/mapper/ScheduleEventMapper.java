package com.lautung.lingshu.oa.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.schedule.ScheduleEvent;
import org.apache.ibatis.annotations.Mapper;

/**
 * 日程事件表（#388，ADR 0080）。查询面在后续票（#390）按「本人组织或受邀」与同事忙闲落 SQL。
 */
@Mapper
public interface ScheduleEventMapper extends BaseMapper<ScheduleEvent> {
}
