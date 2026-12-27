package com.lautung.lingshu.oa.attendance.service.impl;

import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveTypeRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveType;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeSaveRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeUpdateRequest;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AttendanceLeaveTypeServiceImplTest {

    @Test
    void saveTypeTranslatesDuplicateOvertimeCreditException() {
        AttendanceLeaveTypeRepository repository = mock(AttendanceLeaveTypeRepository.class);
        AttendanceLeaveTypeServiceImpl service = new AttendanceLeaveTypeServiceImpl(repository);

        when(repository.countOvertimeCreditTargetsExcludingId(null)).thenReturn(0L);
        when(repository.save(any(AttendanceLeaveType.class)))
                .thenThrow(new DuplicateKeyException("uk_attendance_leave_type_overtime_credit_slot"));

        AttendanceLeaveTypeSaveRequest request = new AttendanceLeaveTypeSaveRequest();
        request.setName("并发调休");
        request.setBalanceRequired(1);
        request.setOvertimeCredit(1);
        request.setStatus(1);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.saveType(request));

        assertEquals(201, error.getCode());
        assertEquals("加班入账目标已存在", error.getMessage());
    }

    @Test
    void updateTypeLocksFirstAndTranslatesDuplicateOvertimeCreditException() {
        AttendanceLeaveTypeRepository repository = mock(AttendanceLeaveTypeRepository.class);
        AttendanceLeaveTypeServiceImpl service = new AttendanceLeaveTypeServiceImpl(repository);

        AttendanceLeaveType existing = new AttendanceLeaveType();
        existing.setId(5L);
        when(repository.lockByIdForUpdate(5L)).thenReturn(Optional.of(existing));
        when(repository.countOvertimeCreditTargetsExcludingId(5L)).thenReturn(0L);
        when(repository.updateFullForm(any(AttendanceLeaveType.class)))
                .thenThrow(new DuplicateKeyException("uk_attendance_leave_type_overtime_credit_slot"));

        AttendanceLeaveTypeUpdateRequest request = new AttendanceLeaveTypeUpdateRequest();
        request.setId(5L);
        request.setName("并发调休");
        request.setBalanceRequired(1);
        request.setOvertimeCredit(1);
        request.setStatus(1);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateType(request));

        assertEquals(201, error.getCode());
        assertEquals("加班入账目标已存在", error.getMessage());
    }

    @Test
    void removeTypeReleasesOvertimeCreditSlotBeforeSoftDelete() {
        AttendanceLeaveTypeRepository repository = mock(AttendanceLeaveTypeRepository.class);
        AttendanceLeaveTypeServiceImpl service = new AttendanceLeaveTypeServiceImpl(repository);

        AttendanceLeaveType existing = new AttendanceLeaveType();
        existing.setId(5L);
        when(repository.lockByIdForUpdate(5L)).thenReturn(Optional.of(existing));
        when(repository.countLedgerReferences(5L)).thenReturn(0L);
        when(repository.countLeaveReferences(5L)).thenReturn(0L);

        service.removeType(5L);

        InOrder order = inOrder(repository);
        order.verify(repository).lockByIdForUpdate(5L);
        order.verify(repository).releaseOvertimeCreditSlot(5L);
        order.verify(repository).removeById(5L);
    }
}
