package com.lautung.lingshu.oa.attendance.service.impl;

import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveLedgerRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveTypeRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveType;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLedgerGrantRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AttendanceLedgerServiceImplTest {

    private final AttendanceLeaveLedgerRepository ledgerRepository =
            mock(AttendanceLeaveLedgerRepository.class);

    private final AttendanceLeaveTypeRepository leaveTypeRepository =
            mock(AttendanceLeaveTypeRepository.class);

    private final AttendanceUserRepository userRepository = mock(AttendanceUserRepository.class);

    private final AttendanceLedgerServiceImpl service = new AttendanceLedgerServiceImpl(
            ledgerRepository, leaveTypeRepository, userRepository);

    @Test
    void grantRejectsChangeHoursOutsideRangeBeforeLoadingType() {
        AttendanceLedgerGrantRequest request = requestWithHours(new BigDecimal("1000.01"));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.grant(request, 2L, DataScope.unrestricted()));

        assertEquals(201, error.getCode());
        assertEquals("调整小时数必须在 -1000 到 1000 之间", error.getMessage());
        verifyNoInteractions(leaveTypeRepository, userRepository, ledgerRepository);
    }

    @Test
    void grantRejectsMoreThanFiveHundredMembersBeforeScopeCheck() {
        AttendanceLeaveType type = new AttendanceLeaveType();
        type.setId(1L);
        type.setStatus(AttendanceLeaveType.STATUS_ENABLED);
        type.setBalanceRequired(1);
        when(leaveTypeRepository.getById(1L)).thenReturn(type);
        AttendanceLedgerGrantRequest request = requestWithHours(BigDecimal.ONE);
        request.setUserIds(IntStream.rangeClosed(1, 501).mapToObj(Long::valueOf).toList());

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.grant(request, 2L, DataScope.unrestricted()));

        assertEquals(201, error.getCode());
        assertEquals("一次最多发放 500 名成员", error.getMessage());
        verifyNoInteractions(userRepository, ledgerRepository);
    }

    private static AttendanceLedgerGrantRequest requestWithHours(BigDecimal hours) {
        AttendanceLedgerGrantRequest request = new AttendanceLedgerGrantRequest();
        request.setLeaveTypeId(1L);
        request.setUserIds(List.of(1L));
        request.setChangeHours(hours);
        return request;
    }
}
