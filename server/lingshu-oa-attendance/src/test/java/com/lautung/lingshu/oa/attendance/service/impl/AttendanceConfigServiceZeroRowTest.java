package com.lautung.lingshu.oa.attendance.service.impl;

import com.lautung.lingshu.oa.attendance.repository.AttendanceGroupMemberRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceGroupRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceHolidayRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveTypeRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceShiftRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceGroup;
import com.lautung.lingshu.oa.model.attendance.AttendanceHoliday;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveType;
import com.lautung.lingshu.oa.model.attendance.AttendanceShift;
import com.lautung.lingshu.oa.vo.attendance.AttendanceGroupUpdateRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceHolidayUpdateRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeUpdateRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceShiftUpdateRequest;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AttendanceConfigServiceZeroRowTest {

    @Test
    void updateGroupFailsExplicitlyWhenZeroRowsAffectedWithoutTouchingMembers() {
        AttendanceGroupRepository groupRepository = mock(AttendanceGroupRepository.class);
        AttendanceGroupMemberRepository memberRepository = mock(AttendanceGroupMemberRepository.class);
        AttendanceShiftRepository shiftRepository = mock(AttendanceShiftRepository.class);
        AttendanceUserRepository userRepository = mock(AttendanceUserRepository.class);
        AttendanceGroupServiceImpl service = new AttendanceGroupServiceImpl(
                groupRepository, memberRepository, shiftRepository, userRepository);

        AttendanceGroup existing = new AttendanceGroup();
        existing.setId(5L);
        when(groupRepository.getById(5L)).thenReturn(existing);
        when(groupRepository.updateById(any(AttendanceGroup.class))).thenReturn(false);

        AttendanceGroupUpdateRequest request = new AttendanceGroupUpdateRequest();
        request.setId(5L);
        request.setName("并发已删");
        request.setMemberUserIds(List.of());

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateGroup(request));

        assertEquals(201, error.getCode());
        assertEquals("考勤组不存在", error.getMessage());
        verify(memberRepository, never()).deleteByGroupId(any());
    }

    @Test
    void updateHolidayFailsExplicitlyWhenZeroRowsAffected() {
        AttendanceHolidayRepository holidayRepository = mock(AttendanceHolidayRepository.class);
        AttendanceHolidayServiceImpl service = new AttendanceHolidayServiceImpl(holidayRepository);

        AttendanceHoliday existing = new AttendanceHoliday();
        existing.setId(5L);
        when(holidayRepository.getById(5L)).thenReturn(existing);
        when(holidayRepository.updateById(any(AttendanceHoliday.class))).thenReturn(false);

        AttendanceHolidayUpdateRequest request = new AttendanceHolidayUpdateRequest();
        request.setId(5L);
        request.setName("并发已删");

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateHoliday(request));

        assertEquals(201, error.getCode());
        assertEquals("节假日不存在", error.getMessage());
    }

    @Test
    void updateShiftFailsExplicitlyWhenZeroRowsAffected() {
        AttendanceShiftRepository shiftRepository = mock(AttendanceShiftRepository.class);
        AttendanceGroupRepository groupRepository = mock(AttendanceGroupRepository.class);
        AttendanceShiftServiceImpl service = new AttendanceShiftServiceImpl(
                shiftRepository, groupRepository);

        AttendanceShift existing = new AttendanceShift();
        existing.setId(5L);
        when(shiftRepository.getById(5L)).thenReturn(existing);
        when(shiftRepository.updateFullForm(any(AttendanceShift.class))).thenReturn(0);

        AttendanceShiftUpdateRequest request = new AttendanceShiftUpdateRequest();
        request.setId(5L);
        request.setName("并发已删");
        request.setStartTime(LocalTime.of(9, 0));
        request.setEndTime(LocalTime.of(18, 0));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateShift(request));

        assertEquals(201, error.getCode());
        assertEquals("班次不存在", error.getMessage());
    }

    @Test
    void updateLeaveTypeFailsExplicitlyWhenZeroRowsAffected() {
        AttendanceLeaveTypeRepository leaveTypeRepository = mock(AttendanceLeaveTypeRepository.class);
        AttendanceLeaveTypeServiceImpl service = new AttendanceLeaveTypeServiceImpl(leaveTypeRepository);

        AttendanceLeaveType existing = new AttendanceLeaveType();
        existing.setId(5L);
        when(leaveTypeRepository.lockByIdForUpdate(5L)).thenReturn(Optional.of(existing));
        when(leaveTypeRepository.updateFullForm(any(AttendanceLeaveType.class))).thenReturn(0);

        AttendanceLeaveTypeUpdateRequest request = new AttendanceLeaveTypeUpdateRequest();
        request.setId(5L);
        request.setName("并发已删");

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateType(request));

        assertEquals(201, error.getCode());
        assertEquals("假期类型不存在", error.getMessage());
    }
}
