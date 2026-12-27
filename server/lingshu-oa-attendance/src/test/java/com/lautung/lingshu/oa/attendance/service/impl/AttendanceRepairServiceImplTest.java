package com.lautung.lingshu.oa.attendance.service.impl;

import com.lautung.lingshu.oa.attendance.repository.AttendancePunchRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceUserRepository;
import com.lautung.lingshu.oa.attendance.service.AttendanceClock;
import com.lautung.lingshu.oa.attendance.service.AttendanceDayStatusService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.vo.attendance.AttendanceDayStatusVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceRepairRequest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AttendanceRepairServiceImplTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 3, 9);
    private static final AttendanceClock FIXED_CLOCK = () -> LocalDateTime.of(2026, 3, 9, 10, 0);

    @Test
    void repairRejectsFutureDateBeforeTouchingRepositories() {
        AttendanceUserRepository userRepository = mock(AttendanceUserRepository.class);
        AttendancePunchRepository punchRepository = mock(AttendancePunchRepository.class);
        AttendanceDayStatusService dayStatusService = mock(AttendanceDayStatusService.class);
        AttendanceRepairServiceImpl service = new AttendanceRepairServiceImpl(
                userRepository, punchRepository, dayStatusService, FIXED_CLOCK);

        AttendanceRepairRequest request = new AttendanceRepairRequest();
        request.setUserId(1L);
        request.setRepairDate(TODAY.plusDays(1));
        request.setClockInTime(LocalTime.of(9, 0));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.repair(request, 2L, DataScope.unrestricted()));

        assertEquals(201, error.getCode());
        assertEquals("补卡日期不能晚于今天", error.getMessage());
        verifyNoInteractions(userRepository, punchRepository, dayStatusService);
    }

    @Test
    void repairSeparatesMissingOutOfScopeAndDisabledUsers() {
        AttendanceUserRepository userRepository = mock(AttendanceUserRepository.class);
        AttendancePunchRepository punchRepository = mock(AttendancePunchRepository.class);
        AttendanceDayStatusService dayStatusService = mock(AttendanceDayStatusService.class);
        AttendanceRepairServiceImpl service = new AttendanceRepairServiceImpl(
                userRepository, punchRepository, dayStatusService, FIXED_CLOCK);
        DataScope scope = DataScope.unrestricted();

        AttendanceRepairRequest request = new AttendanceRepairRequest();
        request.setRepairDate(TODAY);
        request.setClockInTime(LocalTime.of(9, 0));

        request.setUserId(99L);
        when(userRepository.getById(99L)).thenReturn(null);
        BusinessException missing = assertThrows(BusinessException.class,
                () -> service.repair(request, 2L, scope));
        assertEquals("用户不存在", missing.getMessage());

        request.setUserId(98L);
        SysUser outOfScopeUser = new SysUser();
        outOfScopeUser.setId(98L);
        outOfScopeUser.setStatus(0);
        when(userRepository.getById(98L)).thenReturn(outOfScopeUser);
        when(userRepository.isUserInScope(98L, scope)).thenReturn(false);
        BusinessException outOfScope = assertThrows(BusinessException.class,
                () -> service.repair(request, 2L, scope));
        assertEquals("成员不在数据范围内", outOfScope.getMessage());

        request.setUserId(97L);
        SysUser disabledUser = new SysUser();
        disabledUser.setId(97L);
        disabledUser.setStatus(0);
        when(userRepository.getById(97L)).thenReturn(disabledUser);
        when(userRepository.isUserInScope(97L, scope)).thenReturn(true);
        BusinessException disabled = assertThrows(BusinessException.class,
                () -> service.repair(request, 2L, scope));
        assertEquals("成员账号已停用，禁止操作", disabled.getMessage());

        verifyNoInteractions(punchRepository, dayStatusService);
    }

    @Test
    void dayAllowsDisabledUserWithinDataScope() {
        AttendanceUserRepository userRepository = mock(AttendanceUserRepository.class);
        AttendancePunchRepository punchRepository = mock(AttendancePunchRepository.class);
        AttendanceDayStatusService dayStatusService = mock(AttendanceDayStatusService.class);
        AttendanceRepairServiceImpl service = new AttendanceRepairServiceImpl(
                userRepository, punchRepository, dayStatusService, FIXED_CLOCK);
        DataScope scope = DataScope.unrestricted();

        SysUser disabledUser = new SysUser();
        disabledUser.setId(97L);
        disabledUser.setStatus(0);
        when(userRepository.getById(97L)).thenReturn(disabledUser);
        when(userRepository.isUserInScope(97L, scope)).thenReturn(true);
        AttendanceDayStatusVo expected = new AttendanceDayStatusVo();
        when(dayStatusService.day(97L, TODAY)).thenReturn(expected);

        assertSame(expected, service.day(97L, TODAY, scope));
    }
}
