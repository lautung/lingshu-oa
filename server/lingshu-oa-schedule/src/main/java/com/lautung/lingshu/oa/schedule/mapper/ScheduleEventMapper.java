package com.lautung.lingshu.oa.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.schedule.ScheduleEvent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 日程事件表（#388/#390，ADR 0080 §2）：CRUD 走 BaseMapper，三条读面手写。
 *
 * <p>三条手写 SQL 的共同纪律（ADR 0050）：显式 {@code is_deleted = 0}、参数全用 {@code #{}}、
 * 只读 {@code status = 1}（已取消日程不出现在任何读面）。
 */
@Mapper
public interface ScheduleEventMapper extends BaseMapper<ScheduleEvent> {

    /**
     * 我的日程（#390）：本人组织的 + 本人受邀的，与区间 {@code [begin, end)} 相交的未取消日程。
     * 按开始时间升序。
     */
    List<ScheduleEvent> selectMine(@Param("userId") Long userId,
                                  @Param("begin") LocalDateTime begin,
                                  @Param("end") LocalDateTime end);

    /** 待确认受邀（#390，不限日期）：本人受邀、响应态 0、未取消且尚未结束的日程。 */
    List<ScheduleEvent> selectPendingInvites(@Param("userId") Long userId,
                                             @Param("now") LocalDateTime now);

    /**
     * 同事忙闲（#390，ADR 0080 §2）：被查用户「本人组织」或「本人已接受」、可见性非私有、
     * 未取消、与区间相交的日程。标题按可见性由服务层决定是否下发。
     */
    List<ScheduleEvent> selectBusy(@Param("userId") Long userId,
                                   @Param("begin") LocalDateTime begin,
                                   @Param("end") LocalDateTime end);

    /** 按 id 批量取（详情/今日卡片装配参与者名用）；只读存活行。 */
    List<ScheduleEvent> selectAliveByIds(@Param("ids") Collection<Long> ids);
}
