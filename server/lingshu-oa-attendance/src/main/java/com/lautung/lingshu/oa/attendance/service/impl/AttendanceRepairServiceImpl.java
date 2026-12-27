package com.lautung.lingshu.oa.attendance.service.impl;

import com.lautung.lingshu.oa.attendance.repository.AttendancePunchRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceUserRepository;
import com.lautung.lingshu.oa.attendance.service.AttendanceClock;
import com.lautung.lingshu.oa.attendance.service.AttendanceDayStatusService;
import com.lautung.lingshu.oa.attendance.service.AttendanceRepairService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendancePunch;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.attendance.AttendanceDayStatusVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceRepairRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceRepairUserVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * 补卡实现（#281，ADR 0073；#450 四层波，ADR 0086）：补齐/覆盖槽位靠追加 source=2
 * 流水行，不改原行。
 *
 * <p>校验先于写：成员/日期必填、至少一个槽位、双槽位时上班早于下班、成员在数据
 * 范围内、成员已加入考勤组。数据范围判定与查询共用一条 1 = 0 兜底（空集零行）。
 */
@Service
public class AttendanceRepairServiceImpl implements AttendanceRepairService {

    private final AttendanceUserRepository userRepository;

    private final AttendancePunchRepository punchRepository;

    private final AttendanceDayStatusService dayStatusService;

    private final AttendanceClock clock;

    public AttendanceRepairServiceImpl(AttendanceUserRepository userRepository,
                                       AttendancePunchRepository punchRepository,
                                       AttendanceDayStatusService dayStatusService,
                                       AttendanceClock clock) {
        this.userRepository = userRepository;
        this.punchRepository = punchRepository;
        this.dayStatusService = dayStatusService;
        this.clock = clock;
    }

    @Override
    public List<AttendanceRepairUserVo> users(String name, DataScope scope) {
        return userRepository.selectScopedUsers(trimToNull(name), null, scope);
    }

    @Override
    public AttendanceDayStatusVo day(Long userId, LocalDate date, DataScope scope) {
        if (userId == null) {
            throw new BusinessException(201, "成员不能为空");
        }
        if (date == null) {
            throw new BusinessException(201, "补卡日期不能为空");
        }
        AttendanceUserSupport.requireReadableUser(userRepository, userId, scope);
        return dayStatusService.day(userId, date);
    }

    @Override
    @Transactional
    public AttendanceDayStatusVo repair(AttendanceRepairRequest request, Long operatorUserId,
                                        DataScope scope) {
        if (request == null || request.getUserId() == null) {
            throw new BusinessException(201, "成员不能为空");
        }
        if (request.getRepairDate() == null) {
            throw new BusinessException(201, "补卡日期不能为空");
        }
        if (request.getClockInTime() == null && request.getClockOutTime() == null) {
            throw new BusinessException(201, "至少补一个槽位");
        }
        if (request.getClockInTime() != null && request.getClockOutTime() != null
                && !request.getClockInTime().isBefore(request.getClockOutTime())) {
            throw new BusinessException(201, "上班时间必须早于下班时间");
        }
        if (request.getRepairDate().isAfter(clock.now().toLocalDate())) {
            throw new BusinessException(201, "补卡日期不能晚于今天");
        }

        AttendanceUserSupport.requireEnabledVisibleUser(userRepository, request.getUserId(), scope);
        AttendanceDayStatusVo before = dayStatusService.day(request.getUserId(), request.getRepairDate());
        if (!Boolean.TRUE.equals(before.getHasGroup())) {
            throw new BusinessException(201, "成员未加入考勤组");
        }

        LocalDate date = request.getRepairDate();
        if (request.getClockInTime() != null) {
            append(request.getUserId(), date, AttendancePunch.SLOT_IN,
                    request.getClockInTime(), operatorUserId);
        }
        if (request.getClockOutTime() != null) {
            append(request.getUserId(), date, AttendancePunch.SLOT_OUT,
                    request.getClockOutTime(), operatorUserId);
        }
        return dayStatusService.day(request.getUserId(), date);
    }

    private void append(Long userId, LocalDate date, int slot,
                        LocalTime time, Long operatorUserId) {
        AttendancePunch punch = new AttendancePunch();
        punch.setUserId(userId);
        punch.setPunchDate(date);
        punch.setSlot(slot);
        punch.setPunchTime(date.atTime(time));
        punch.setSource(AttendancePunch.SOURCE_REPAIR);
        punch.setOperatorUserId(operatorUserId);
        punchRepository.save(punch);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
