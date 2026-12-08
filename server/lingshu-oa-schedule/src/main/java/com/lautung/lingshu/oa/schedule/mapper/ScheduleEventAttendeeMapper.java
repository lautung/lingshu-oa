package com.lautung.lingshu.oa.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.schedule.ScheduleEventAttendee;
import org.apache.ibatis.annotations.Mapper;

/**
 * 日程受邀关系表（#388，ADR 0080）：纯关系表、硬删；受邀人列表与响应回写在后续票（#390）。
 */
@Mapper
public interface ScheduleEventAttendeeMapper extends BaseMapper<ScheduleEventAttendee> {
}
