package com.lautung.lingshu.oa.schedule.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import com.lautung.lingshu.oa.model.schedule.MeetingRoomBooking;
import com.lautung.lingshu.oa.model.schedule.ScheduleEvent;
import com.lautung.lingshu.oa.schedule.repository.MeetingBookingRepository;
import com.lautung.lingshu.oa.schedule.repository.MeetingRoomRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleEventAttendeeRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleEventRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleUserRepository;
import com.lautung.lingshu.oa.schedule.service.MeetingBookingService;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventQueryVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventVo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;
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

/** #510/#505：我的日程查询跨度上限、极端日期溢出保护与带会议室同键重放/跨路径撞键。 */
class ScheduleEventServiceImplTest {

    private final ScheduleEventRepository eventRepository = mock(ScheduleEventRepository.class);
    private final ScheduleEventAttendeeRepository attendeeRepository =
            mock(ScheduleEventAttendeeRepository.class);
    private final ScheduleUserRepository userRepository = mock(ScheduleUserRepository.class);
    private final MeetingBookingService bookingService = mock(MeetingBookingService.class);
    private final MeetingRoomRepository roomRepository = mock(MeetingRoomRepository.class);
    private final MeetingBookingRepository bookingRepository = mock(MeetingBookingRepository.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);

    private final ScheduleEventServiceImpl service = new ScheduleEventServiceImpl(
            eventRepository,
            attendeeRepository,
            userRepository,
            bookingService,
            roomRepository,
            bookingRepository,
            txManager);

    @BeforeEach
    void stubTransaction() {
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    }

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

    @Test
    void createRejectsCrossPathReplayBookingWithoutEventId() {
        when(bookingService.findReplayBooking(1L, "cross-key"))
                .thenReturn(Optional.of(replayBooking(null)));

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.create(1L, roomRequest("cross-key")));

        assertEquals(201, rejection.getCode());
        assertEquals("提交标识已被使用", rejection.getMessage());
        verify(eventRepository, never()).save(any());
    }

    @Test
    void createRejectsCrossPathReplayBookingWithoutEventIdInsideRoomLock() {
        when(bookingService.lockRoomRow(3L)).thenReturn(enabledRoom());
        when(bookingService.findReplayBooking(1L, "lock-key"))
                .thenReturn(Optional.empty(), Optional.of(replayBooking(null)));

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.create(1L, roomRequest("lock-key")));

        assertEquals(201, rejection.getCode());
        assertEquals("提交标识已被使用", rejection.getMessage());
        verify(bookingService).lockRoomRow(3L);
        verify(bookingService, never()).requireRoomBookable(any());
        verify(bookingService, never()).createForEvent(any(), any(), any(), any(), any(), any(), any());
        verify(eventRepository, never()).save(any());
    }

    @Test
    void createReturnsOriginalEventForReplayBookingWithEventId() {
        when(bookingService.findReplayBooking(1L, "replay-key"))
                .thenReturn(Optional.of(replayBooking(42L)));
        ScheduleEvent event = new ScheduleEvent();
        event.setId(42L);
        event.setTitle("原日程");
        event.setOrganizerUserId(1L);
        LocalDateTime start = LocalDate.now().plusDays(1).atTime(10, 0);
        event.setStartTime(start);
        event.setEndTime(start.plusHours(1));
        event.setVisibility(1);
        event.setStatus(1);
        when(eventRepository.getById(42L)).thenReturn(event);
        when(attendeeRepository.listRowsByEventIds(any())).thenReturn(List.of());
        when(bookingRepository.listByEventIds(any())).thenReturn(List.of());
        when(userRepository.listUserRefs(any())).thenReturn(List.of());

        ScheduleEventVo vo = service.create(1L, roomRequest("replay-key"));

        assertEquals(42L, vo.getId());
        assertEquals("原日程", vo.getTitle());
        verify(eventRepository, never()).save(any());
        verify(bookingService, never()).createForEvent(any(), any(), any(), any(), any(), any(), any());
    }

    private static ScheduleEventSaveRequest roomRequest(String key) {
        ScheduleEventSaveRequest request = new ScheduleEventSaveRequest();
        LocalDateTime start = LocalDate.now().plusDays(1).atTime(10, 0);
        request.setTitle("带会议室日程");
        request.setStartTime(start);
        request.setEndTime(start.plusHours(1));
        request.setAllDay(0);
        request.setVisibility(1);
        request.setRoomId(3L);
        request.setClientRequestId(key);
        return request;
    }

    private static MeetingRoomBooking replayBooking(Long eventId) {
        MeetingRoomBooking booking = new MeetingRoomBooking();
        booking.setId(9L);
        booking.setEventId(eventId);
        return booking;
    }

    private static MeetingRoom enabledRoom() {
        MeetingRoom room = new MeetingRoom();
        room.setId(3L);
        room.setName("会议室");
        room.setStatus(1);
        room.setNeedApproval(0);
        return room;
    }
}
