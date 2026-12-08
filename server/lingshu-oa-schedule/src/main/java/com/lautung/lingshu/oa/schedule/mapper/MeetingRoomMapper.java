package com.lautung.lingshu.oa.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 会议室主数据表（#388/#389，ADR 0080）：CRUD 走 BaseMapper，两处需要手写：
 * 并发占坑前的行锁与「是否已有过预约」的删除保护判定。
 */
@Mapper
public interface MeetingRoomMapper extends BaseMapper<MeetingRoom> {

    /**
     * 锁住会议室行（#389，ADR 0080 §4）：并发预约必须先在<em>同一事务内</em>串行化，
     * 再按半开区间判重。返回 {@code null} 表示会议室已被删除。
     */
    MeetingRoom selectForUpdate(@Param("id") Long id);

    /** 该室是否有过（未删的）预约记录：有过则只停用不删除。 */
    long countBookings(@Param("roomId") Long roomId);
}
