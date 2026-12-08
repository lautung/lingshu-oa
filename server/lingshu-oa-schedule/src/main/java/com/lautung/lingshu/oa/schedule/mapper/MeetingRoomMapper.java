package com.lautung.lingshu.oa.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import org.apache.ibatis.annotations.Mapper;

/**
 * 会议室主数据表（#388，ADR 0080）。CRUD 与停用/删除保护在后续票（#389）。
 */
@Mapper
public interface MeetingRoomMapper extends BaseMapper<MeetingRoom> {
}
