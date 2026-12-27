package com.lautung.lingshu.oa.attendance.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.attendance.repository.AttendanceOvertimeRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceStatRepository;
import com.lautung.lingshu.oa.attendance.service.AttendanceDayStatusService;
import com.lautung.lingshu.oa.model.attendance.AttendanceDayStatus;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.attendance.AttendanceDayStatusVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceStatVo;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 月度统计批处理单测（#492）：验证 {@code page()} 通过 {@code daysForUsers} 一次批量推导，
 * 不再逐人调用 {@code days()}。
 */
class AttendanceStatServiceImplTest {

    private final AttendanceStatRepository statRepository = mock(AttendanceStatRepository.class);
    private final AttendanceOvertimeRepository overtimeRepository =
            mock(AttendanceOvertimeRepository.class);
    private final AttendanceDayStatusService dayStatusService =
            mock(AttendanceDayStatusService.class);

    private final AttendanceStatServiceImpl service =
            new AttendanceStatServiceImpl(statRepository, overtimeRepository, dayStatusService);

    @Test
    void pageBatchDerivesAllUsersInSingleCall() {
        YearMonth ym = YearMonth.of(2026, 2);
        LocalDate begin = ym.atDay(1);
        LocalDate end = ym.atEndOfMonth();
        when(dayStatusService.resolveMonth("2026-02")).thenReturn(ym);

        AttendanceStatVo u1 = new AttendanceStatVo();
        u1.setUserId(1L);
        AttendanceStatVo u2 = new AttendanceStatVo();
        u2.setUserId(2L);
        Page<AttendanceStatVo> page = new Page<>(1, 10);
        page.setRecords(List.of(u1, u2));
        when(statRepository.pageStats(page, begin, end, DataScope.unrestricted())).thenReturn(page);
        when(overtimeRepository.listApprovedByApplicantIdsAndDateRange(
                List.of(1L, 2L), begin, end)).thenReturn(List.of());

        AttendanceDayStatusVo workday = new AttendanceDayStatusVo();
        workday.setWorkday(true);
        workday.setStatus(AttendanceDayStatus.NORMAL);
        when(dayStatusService.daysForUsers(List.of(1L, 2L), begin, end))
                .thenReturn(Map.of(1L, List.of(workday), 2L, List.of(workday)));

        IPage<AttendanceStatVo> result = service.page(page, "2026-02", DataScope.unrestricted());

        assertEquals(2, result.getRecords().size());
        assertEquals(1, result.getRecords().get(0).getRequiredDays());
        assertEquals(1, result.getRecords().get(1).getActualDays());
        verify(dayStatusService, times(1)).daysForUsers(anyCollection(), any(), any());
        verify(dayStatusService, never()).days(any(), any(), any());
    }
}
