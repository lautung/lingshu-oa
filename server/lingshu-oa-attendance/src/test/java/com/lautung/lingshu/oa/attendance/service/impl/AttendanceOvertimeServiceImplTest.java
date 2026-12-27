package com.lautung.lingshu.oa.attendance.service.impl;

import com.lautung.lingshu.oa.attendance.application.AttendanceOvertimeDocumentAdapter;
import com.lautung.lingshu.oa.attendance.application.DocumentLifecycle;
import com.lautung.lingshu.oa.attendance.application.DocumentSnapshot;
import com.lautung.lingshu.oa.attendance.application.SubmitPlan;
import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveLedgerRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveTypeRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceOvertimeRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceApplyStatus;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveType;
import com.lautung.lingshu.oa.model.attendance.AttendanceOvertime;
import com.lautung.lingshu.oa.vo.attendance.AttendanceOvertimeSaveRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceOvertimeUpdateRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AttendanceOvertimeServiceImplTest {

    @Test
    void saveDraftRejectsDurationUnder60Seconds() {
        AttendanceOvertimeRepository overtimeRepository = mock(AttendanceOvertimeRepository.class);
        DocumentLifecycle lifecycle = mock(DocumentLifecycle.class);
        AttendanceOvertimeDocumentAdapter adapter = new AttendanceOvertimeDocumentAdapter(
                overtimeRepository,
                mock(AttendanceLeaveTypeRepository.class),
                mock(AttendanceLeaveLedgerRepository.class));
        AttendanceOvertimeServiceImpl service = new AttendanceOvertimeServiceImpl(
                overtimeRepository, lifecycle, adapter);

        AttendanceOvertimeSaveRequest request = new AttendanceOvertimeSaveRequest();
        request.setOvertimeDate(LocalDate.of(2026, 3, 9));
        request.setStartTime(LocalTime.of(18, 0, 0));
        request.setEndTime(LocalTime.of(18, 0, 59));
        request.setReason("不足一分钟");

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.saveDraft(1L, request));

        assertEquals(201, error.getCode());
        assertEquals("加班时长至少 1 分钟", error.getMessage());
        verifyNoInteractions(lifecycle);
    }

    @Test
    void updateDraftRejectsDurationUnder60Seconds() {
        AttendanceOvertimeRepository overtimeRepository = mock(AttendanceOvertimeRepository.class);
        DocumentLifecycle lifecycle = mock(DocumentLifecycle.class);
        AttendanceOvertimeDocumentAdapter adapter = new AttendanceOvertimeDocumentAdapter(
                overtimeRepository,
                mock(AttendanceLeaveTypeRepository.class),
                mock(AttendanceLeaveLedgerRepository.class));
        AttendanceOvertimeServiceImpl service = new AttendanceOvertimeServiceImpl(
                overtimeRepository, lifecycle, adapter);

        AttendanceOvertimeUpdateRequest request = new AttendanceOvertimeUpdateRequest();
        request.setId(9L);
        request.setOvertimeDate(LocalDate.of(2026, 3, 9));
        request.setStartTime(LocalTime.of(18, 0, 0));
        request.setEndTime(LocalTime.of(18, 0, 30));
        request.setReason("不足一分钟");

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateDraft(1L, request));

        assertEquals(201, error.getCode());
        assertEquals("加班时长至少 1 分钟", error.getMessage());
        verifyNoInteractions(lifecycle);
    }

    @Test
    void adapterPrepareSubmitRejectsUnder60SecondsAndAcceptsOneMinute() {
        AttendanceLeaveTypeRepository leaveTypeRepository = mock(AttendanceLeaveTypeRepository.class);
        AttendanceLeaveType creditType = new AttendanceLeaveType();
        creditType.setId(1L);
        when(leaveTypeRepository.listEnabledOvertimeCreditTargets()).thenReturn(List.of(creditType));

        AttendanceOvertimeDocumentAdapter adapter = new AttendanceOvertimeDocumentAdapter(
                mock(AttendanceOvertimeRepository.class),
                leaveTypeRepository,
                mock(AttendanceLeaveLedgerRepository.class));

        AttendanceOvertime shortOvertime = new AttendanceOvertime();
        shortOvertime.setId(10L);
        shortOvertime.setApplicantId(1L);
        shortOvertime.setOvertimeDate(LocalDate.of(2026, 3, 9));
        shortOvertime.setStartTime(LocalTime.of(18, 0, 0));
        shortOvertime.setEndTime(LocalTime.of(18, 0, 59));
        shortOvertime.setReason("不足一分钟");
        shortOvertime.setStatus(AttendanceApplyStatus.DRAFT.code());

        BusinessException error = assertThrows(BusinessException.class,
                () -> adapter.prepareSubmit(new DocumentSnapshot<>(
                        shortOvertime, 10L, 1L, AttendanceApplyStatus.DRAFT)));
        assertEquals(201, error.getCode());
        assertEquals("加班时长至少 1 分钟", error.getMessage());

        AttendanceOvertime oneMinute = new AttendanceOvertime();
        oneMinute.setId(11L);
        oneMinute.setApplicantId(1L);
        oneMinute.setOvertimeDate(LocalDate.of(2026, 3, 9));
        oneMinute.setStartTime(LocalTime.of(18, 0, 0));
        oneMinute.setEndTime(LocalTime.of(18, 1, 0));
        oneMinute.setReason("满一分钟");
        oneMinute.setStatus(AttendanceApplyStatus.DRAFT.code());

        SubmitPlan<BigDecimal> plan = adapter.prepareSubmit(new DocumentSnapshot<>(
                oneMinute, 11L, 1L, AttendanceApplyStatus.DRAFT));
        assertTrue(plan.snapshot().compareTo(BigDecimal.ZERO) > 0);
        assertEquals(new BigDecimal("0.02"), plan.snapshot());
    }
}
