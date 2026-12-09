package com.lautung.lingshu.oa.schedule.approval;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.schedule.MeetingBookingStatus;
import com.lautung.lingshu.oa.model.schedule.MeetingRoomBooking;
import com.lautung.lingshu.oa.model.schedule.ScheduleBusinessTypes;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallback;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.schedule.mapper.MeetingBookingMapper;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 会议室预约审批回调（#389，ADR 0080 §4 / ADR 0067）：审批终态时由 process 在动作同一事务内调用。
 *
 * <p>映射：APPROVED → 2 已生效；REJECTED → -1；WITHDRAWN → -2。拒绝与撤回都释放时段
 * （占用集合只认 1/2），并允许改时段后同单重提。同值 no-op、异值回滚由本类自己仲裁：
 * 预约状态机（审批中 → 终态）是唯一仲裁，CAS 0 行时重读，若已是同值则 no-op。
 *
 * <p>本类不放 {@code @Lazy}：它不依赖 service（只依赖 mapper），没有装配环。
 */
@Component
public class ScheduleBookingApprovalCallback implements BusinessApprovalCallback {

    private final MeetingBookingMapper bookingMapper;

    public ScheduleBookingApprovalCallback(MeetingBookingMapper bookingMapper) {
        this.bookingMapper = bookingMapper;
    }

    @Override
    public String businessType() {
        return ScheduleBusinessTypes.ROOM_BOOKING;
    }

    @Override
    public void onTerminal(Long businessId, BusinessApprovalOutcome outcome) {
        if (businessId == null || outcome == null) {
            throw new BusinessException(201, "预约终态回写参数不完整");
        }
        MeetingRoomBooking booking = bookingMapper.selectById(businessId);
        if (booking == null) {
            throw new BusinessException(201, "预约不存在");
        }
        int target = terminalStatusOf(outcome);
        if (Integer.valueOf(target).equals(booking.getStatus())) {
            return;
        }
        if (!Integer.valueOf(MeetingBookingStatus.SUBMITTED.code()).equals(booking.getStatus())) {
            throw new BusinessException(201, "预约终态冲突");
        }
        int updated = bookingMapper.update(null, new LambdaUpdateWrapper<MeetingRoomBooking>()
                .eq(MeetingRoomBooking::getId, businessId)
                .eq(MeetingRoomBooking::getStatus, MeetingBookingStatus.SUBMITTED.code())
                .set(MeetingRoomBooking::getStatus, target)
                .set(MeetingRoomBooking::getFinishTime, LocalDateTime.now()));
        if (updated == 0) {
            MeetingRoomBooking current = bookingMapper.selectById(businessId);
            if (current != null && Integer.valueOf(target).equals(current.getStatus())) {
                return;
            }
            throw new BusinessException(201, "预约终态冲突");
        }
    }

    /** 审批结果 → 预约终态的映射唯一 owner。 */
    private static int terminalStatusOf(BusinessApprovalOutcome outcome) {
        return switch (outcome) {
            case APPROVED -> MeetingBookingStatus.ACTIVE.code();
            case REJECTED -> MeetingBookingStatus.REJECTED.code();
            case WITHDRAWN -> MeetingBookingStatus.WITHDRAWN.code();
        };
    }
}
