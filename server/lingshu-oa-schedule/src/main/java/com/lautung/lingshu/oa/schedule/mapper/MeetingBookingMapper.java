package com.lautung.lingshu.oa.schedule.mapper;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.schedule.MeetingRoomBooking;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingQueryVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingSlotVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingVo;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 会议室预约的判重、时间轴与台账读（#389，ADR 0080 §4/§6）。
 *
 * <p>三条手写 SQL 的共同纪律（ADR 0050）：显式 {@code is_deleted = 0}、参数全用
 * {@code #{}}、占用集合只认 {@code status IN (1, 2)}。
 */
public interface MeetingBookingMapper extends com.baomidou.mybatisplus.core.mapper.BaseMapper<MeetingRoomBooking> {

    /**
     * 半开区间判重（#389，ADR 0080 §4）：同室、占用态、与给定区间相交的行数。
     * 重提时传 {@code excludeId} 排除自身。调用方必须已在同一事务里锁住会议室行。
     */
    long countOverlapping(@Param("roomId") Long roomId,
                          @Param("startTime") LocalDateTime startTime,
                          @Param("endTime") LocalDateTime endTime,
                          @Param("excludeId") Long excludeId);

    /**
     * 全部会议室某日（半开区间）的占用段，一次取完（#389 时间轴）。
     *
     * <p>逐室查询会让「每槽再去查预约行/日程/受邀」变成 N+1；这一条同时带出脱敏判定
     * 需要的关联日程可见性与「本人是否已接受」标记，服务层只需内存分组。
     */
    List<MeetingBookingSlotVo> selectSlotsForDay(@Param("viewerUserId") Long viewerUserId,
                                                 @Param("dayStart") LocalDateTime dayStart,
                                                 @Param("dayEnd") LocalDateTime dayEnd);

    /** 后台台账分页：五档数据范围落 {@code dept_id} 与 {@code applicant_user_id}。 */
    IPage<MeetingBookingVo> selectLedgerPage(Page<MeetingBookingVo> page,
                                             @Param("query") MeetingBookingQueryVo query,
                                             @Param("scope") DataScope scope);

    /** 台账详情：同一范围门，不可靠 ID 绕过。 */
    MeetingBookingVo selectLedgerDetail(@Param("id") Long id,
                                        @Param("scope") DataScope scope);

    /** 部门名批量读（台账/我的预约行展示）：只读存活行，显式 is_deleted = 0（ADR 0050）。 */
    List<java.util.Map<String, Object>> selectDeptNames(@Param("deptIds") java.util.Collection<Long> deptIds);
}
