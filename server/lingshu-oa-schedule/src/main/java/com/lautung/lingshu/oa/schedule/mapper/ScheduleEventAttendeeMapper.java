package com.lautung.lingshu.oa.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.schedule.ScheduleEventAttendee;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventAttendeeRowVo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

/**
 * 日程受邀关系表（#388/#390，ADR 0080 §2）：纯关系表、硬删。
 *
 * <p>组织者改起止时间时整批重置响应态；受邀人各自响应自己那一行。手写读只此一条
 * （受邀人名批量装配），其余走 BaseMapper。
 */
@Mapper
public interface ScheduleEventAttendeeMapper extends BaseMapper<ScheduleEventAttendee> {

    /** 一批日程的受邀人（含响应态与展示名）：只读存活账号（ADR 0050）；空集合得零行。 */
    List<ScheduleEventAttendeeRowVo> selectByEventIds(@Param("eventIds") Collection<Long> eventIds);
}
