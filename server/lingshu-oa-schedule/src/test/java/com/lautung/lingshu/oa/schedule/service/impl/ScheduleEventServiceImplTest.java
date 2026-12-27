package com.lautung.lingshu.oa.schedule.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.schedule.repository.MeetingBookingRepository;
import com.lautung.lingshu.oa.schedule.repository.MeetingRoomRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleEventAttendeeRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleEventRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleUserRepository;
import com.lautung.lingshu.oa.schedule.service.MeetingBookingService;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventQueryVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventSaveRequest;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** #510：我的日程查询跨度上限与极端日期溢出保护（中 60、低 229e）。 */
class ScheduleEventServiceImplTest {

    private final ScheduleEventRepository eventRepository = mock(ScheduleEventRepository.class);
    private final ScheduleEventAttendeeRepository attendeeRepository =
            mock(ScheduleEventAttendeeRepository.class);
    private final ScheduleUserRepository userRepository = mock(ScheduleUserRepository.class);
    private final MeetingBookingService bookingService = mock(MeetingBookingService.class);
    private final MeetingRoomRepository roomRepository = mock(MeetingRoomRepository.class);
    private final MeetingBookingRepository bookingRepository = mock(MeetingBookingRepository.class);

    private final ScheduleEventServiceImpl service = new ScheduleEventServiceImpl(
            eventRepository,
            attendeeRepository,
            userRepository,
            bookingService,
            roomRepository,
            bookingRepository,
            mock(PlatformTransactionManager.class));

    @Test
    void mineRejectsSpanOver366DaysBeforeQuerying() {
        ScheduleEventQueryVo query = new ScheduleEventQueryVo();
        LocalDate begin = LocalDate.of(2026, 1, 1);
        query.setBeginDate(begin);
        query.setEndDate(begin.plusDays(367));

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.mine(1L, query));

        assertEquals(201, rejection.getCode());
        assertEquals("查询日期跨度不能超过 366 天", rejection.getMessage());
        verify(eventRepository, never()).listMine(any(), any(), any());
    }

    @Test
    void mineAllowsExactly366Days() {
        ScheduleEventQueryVo query = new ScheduleEventQueryVo();
        LocalDate begin = LocalDate.of(2026, 1, 1);
        query.setBeginDate(begin);
        query.setEndDate(begin.plusDays(366));
        when(eventRepository.listMine(1L, begin.atStartOfDay(),
                begin.plusDays(367).atStartOfDay())).thenReturn(List.of());

        assertEquals(List.of(), service.mine(1L, query));
    }

    @Test
    void mineRejectsEndDateAtMaxInsteadOfOverflowingPlusDays() {
        ScheduleEventQueryVo query = new ScheduleEventQueryVo();
        query.setBeginDate(LocalDate.MAX.minusDays(1));
        query.setEndDate(LocalDate.MAX);

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.mine(1L, query));

        assertEquals(201, rejection.getCode());
        assertEquals("日期超出支持范围", rejection.getMessage());
        verify(eventRepository, never()).listMine(any(), any(), any());
    }

    @Test
    void mineRejectsDefaultRangeOverflowAtMax() {
        ScheduleEventQueryVo query = new ScheduleEventQueryVo();
        query.setBeginDate(LocalDate.MAX);

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.mine(1L, query));

        assertEquals(201, rejection.getCode());
        assertEquals("日期超出支持范围", rejection.getMessage());
    }

    @Test
    void freeBusyRejectsMaxDateBeforeLookingUpTarget() {
        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.freeBusy(1L, 2L, LocalDate.MAX));

        assertEquals(201, rejection.getCode());
        assertEquals("日期超出支持范围", rejection.getMessage());
        verify(userRepository, never()).listUserRefs(any());
    }

    @Test
    void createRejectsAllDayOverflowAtMaxDate() {
        ScheduleEventSaveRequest request = new ScheduleEventSaveRequest();
        request.setTitle("溢出日程");
        request.setStartTime(LocalDateTime.of(LocalDate.MAX, LocalTime.of(10, 0)));
        request.setEndTime(LocalDateTime.of(LocalDate.MAX, LocalTime.of(11, 0)));
        request.setAllDay(1);
        request.setVisibility(1);

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.create(1L, request));

        assertEquals(201, rejection.getCode());
        assertEquals("日期超出支持范围", rejection.getMessage());
        verify(eventRepository, never()).save(any());
    }
}
