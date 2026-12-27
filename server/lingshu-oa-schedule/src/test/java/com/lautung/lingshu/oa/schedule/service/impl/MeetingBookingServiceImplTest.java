package com.lautung.lingshu.oa.schedule.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import com.lautung.lingshu.oa.model.schedule.MeetingRoomBooking;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.process.business.BusinessApprovalStarter;
import com.lautung.lingshu.oa.schedule.repository.MeetingBookingRepository;
import com.lautung.lingshu.oa.schedule.repository.MeetingRoomRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleEventRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleUserRepository;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingVo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** #510（中 53）：预约创建同键重放与唯一键冲突命名 201。 */
class MeetingBookingServiceImplTest {

    private final MeetingBookingRepository bookingRepository = mock(MeetingBookingRepository.class);
    private final MeetingRoomRepository roomRepository = mock(MeetingRoomRepository.class);
    private final ScheduleEventRepository eventRepository = mock(ScheduleEventRepository.class);
    private final ScheduleUserRepository userRepository = mock(ScheduleUserRepository.class);
    private final BusinessApprovalStarter approvalStarter = mock(BusinessApprovalStarter.class);
    private final BusinessApprovalReader approvalReader = mock(BusinessApprovalReader.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);

    private final MeetingBookingServiceImpl service = new MeetingBookingServiceImpl(
            bookingRepository,
            roomRepository,
            eventRepository,
            userRepository,
            approvalStarter,
            approvalReader,
            txManager);

    @BeforeEach
    void stubTransaction() {
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(roomRepository.findForUpdate(3L)).thenReturn(Optional.of(enabledRoom()));
        when(userRepository.findDeptId(1L)).thenReturn(Optional.of(9L));
    }

    @Test
    void freeRoomCreateReplaysExistingBookingForSameKeyBeforeTouchingTransaction() {
        MeetingRoomBooking existing = existingBooking();
        when(bookingRepository.findByApplicantAndIdempotencyKey(1L, "key-replay"))
                .thenReturn(Optional.of(existing));
        when(bookingRepository.getById(55L)).thenReturn(existing);
        when(bookingRepository.save(any(MeetingRoomBooking.class)))
                .thenThrow(new DuplicateKeyException("uk_meeting_booking_applicant_idempotency"));

        MeetingBookingVo vo = service.create(1L, request("key-replay"));

        assertEquals(55L, vo.getId());
        assertEquals("原预约", vo.getSubject());
        verify(bookingRepository, never()).save(any(MeetingRoomBooking.class));
    }

    @Test
    void duplicateKeyWithoutReplayRowIsNamed201InsteadOf500() {
        when(bookingRepository.findByApplicantAndIdempotencyKey(1L, "key-clash"))
                .thenReturn(Optional.empty());
        when(bookingRepository.countOverlapping(any(), any(), any(), any())).thenReturn(0L);
        when(bookingRepository.save(any(MeetingRoomBooking.class)))
                .thenThrow(new DuplicateKeyException("uk_meeting_booking_applicant_idempotency"));
        when(approvalReader.inFlightBusinessIdByKey(any(), any(), any())).thenReturn(null);

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.create(1L, request("key-clash")));

        assertEquals(201, rejection.getCode());
        assertEquals("提交标识已被使用", rejection.getMessage());
    }

    @Test
    void findReplayBookingDistinguishesBookingWithoutEventFromMissingKey() {
        MeetingRoomBooking existing = existingBooking();
        when(bookingRepository.findByApplicantAndIdempotencyKey(1L, "key-no-event"))
                .thenReturn(Optional.of(existing));
        when(bookingRepository.findByApplicantAndIdempotencyKey(1L, "key-missing"))
                .thenReturn(Optional.empty());

        Optional<MeetingRoomBooking> replay = service.findReplayBooking(1L, "  key-no-event ");

        assertEquals(true, replay.isPresent());
        assertEquals(null, replay.get().getEventId());
        assertEquals(Optional.empty(), service.findReplayBooking(1L, "key-missing"));
        assertEquals(Optional.empty(), service.findReplayBooking(null, "key-missing"));
        assertEquals(Optional.empty(), service.findReplayBooking(1L, " "));
    }

    @Test
    void createForEventRejectsCrossPathReplayBookingWithoutEventId() {
        when(bookingRepository.findByApplicantAndIdempotencyKey(1L, "key-cross"))
                .thenReturn(Optional.of(existingBooking()));
        LocalDateTime start = LocalDate.now().plusDays(1).atTime(10, 0);

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.createForEvent(1L, 77L, 3L, "新日程", start, start.plusHours(1),
                        "key-cross"));

        assertEquals(201, rejection.getCode());
        assertEquals("提交标识已被使用", rejection.getMessage());
        verify(bookingRepository, never()).save(any(MeetingRoomBooking.class));
    }

    private static MeetingBookingSaveRequest request(String key) {
        MeetingBookingSaveRequest request = new MeetingBookingSaveRequest();
        request.setRoomId(3L);
        request.setSubject("新预约");
        LocalDateTime start = LocalDate.now().plusDays(1).atTime(10, 0);
        request.setStartTime(start);
        request.setEndTime(start.plusHours(1));
        request.setIdempotencyKey(key);
        return request;
    }

    private static MeetingRoom enabledRoom() {
        MeetingRoom room = new MeetingRoom();
        room.setId(3L);
        room.setName("会议室");
        room.setStatus(1);
        room.setNeedApproval(0);
        return room;
    }

    private static MeetingRoomBooking existingBooking() {
        MeetingRoomBooking booking = new MeetingRoomBooking();
        booking.setId(55L);
        booking.setRoomId(3L);
        booking.setApplicantUserId(1L);
        booking.setSubject("原预约");
        LocalDateTime start = LocalDate.now().plusDays(1).atTime(10, 0);
        booking.setStartTime(start);
        booking.setEndTime(start.plusHours(1));
        booking.setStatus(2);
        booking.setIdempotencyKey("key-replay");
        return booking;
    }
}
