package com.lautung.lingshu.oa.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.schedule.MeetingRoomBooking;
import org.apache.ibatis.annotations.Mapper;

/**
 * 会议室预约表（#388，ADR 0080）。占用判重、时间轴与台账查询在后续票（#389）落 SQL。
 */
@Mapper
public interface MeetingRoomBookingMapper extends BaseMapper<MeetingRoomBooking> {
}
