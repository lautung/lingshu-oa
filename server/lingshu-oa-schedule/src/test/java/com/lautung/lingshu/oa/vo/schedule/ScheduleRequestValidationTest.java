package com.lautung.lingshu.oa.vo.schedule;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** #510：日程、会议室与预约请求 DTO 的 JSR-303 必填、时间先后与值域约束，文案镜像服务层 201。 */
class ScheduleRequestValidationTest {

    private static final Validator VALIDATOR =
            Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void scheduleEventSaveAndUpdateConstraints() {
        assertEquals(Set.of(), messages(validEventSave()));
        assertEquals(Set.of(), messages(validEventUpdate()));

        ScheduleEventSaveRequest blankTitle = validEventSave();
        blankTitle.setTitle("   ");
        assertEquals(Set.of("日程主题不能为空"), messages(blankTitle));

        ScheduleEventSaveRequest nullStart = validEventSave();
        nullStart.setStartTime(null);
        assertEquals(Set.of("日程起止时间不能为空"), messages(nullStart));

        ScheduleEventSaveRequest nullEnd = validEventSave();
        nullEnd.setEndTime(null);
        assertEquals(Set.of("日程起止时间不能为空"), messages(nullEnd));

        ScheduleEventSaveRequest badAllDay = validEventSave();
        badAllDay.setAllDay(2);
        assertEquals(Set.of("是否全天不合法"), messages(badAllDay));

        ScheduleEventSaveRequest badVisibility = validEventSave();
        badVisibility.setVisibility(3);
        assertEquals(Set.of("日程可见性不合法"), messages(badVisibility));

        ScheduleEventSaveRequest reversed = validEventSave();
        reversed.setStartTime(LocalDateTime.of(2026, 3, 10, 11, 0));
        reversed.setEndTime(LocalDateTime.of(2026, 3, 10, 10, 0));
        assertEquals(Set.of("结束时间必须晚于开始时间"), messages(reversed));

        // 全天的零时长文案由服务层归一化后给出，DTO 不抢答「结束晚于开始」。
        ScheduleEventSaveRequest allDayZero = validEventSave();
        allDayZero.setAllDay(1);
        allDayZero.setStartTime(LocalDateTime.of(2026, 3, 10, 0, 0));
        allDayZero.setEndTime(LocalDateTime.of(2026, 3, 10, 0, 0));
        assertEquals(Set.of(), messages(allDayZero));

        ScheduleEventUpdateRequest nullId = validEventUpdate();
        nullId.setId(null);
        assertEquals(Set.of("日程 id 不能为空"), messages(nullId));

        ScheduleEventUpdateRequest zeroId = validEventUpdate();
        zeroId.setId(0L);
        assertEquals(Set.of("日程不存在"), messages(zeroId));
    }

    @Test
    void attendeeResponseAndMinutesConstraints() {
        ScheduleAttendeeResponseRequest valid = new ScheduleAttendeeResponseRequest();
        valid.setResponseStatus(1);
        assertEquals(Set.of(), messages(valid));

        ScheduleAttendeeResponseRequest nullResponse = new ScheduleAttendeeResponseRequest();
        assertEquals(Set.of("响应状态不能为空"), messages(nullResponse));

        ScheduleAttendeeResponseRequest badResponse = new ScheduleAttendeeResponseRequest();
        badResponse.setResponseStatus(3);
        assertEquals(Set.of("响应状态不合法"), messages(badResponse));

        ScheduleMinutesRequest clear = new ScheduleMinutesRequest();
        assertEquals(Set.of(), messages(clear));

        ScheduleMinutesRequest validMinutes = new ScheduleMinutesRequest();
        validMinutes.setSummary("纪要");
        validMinutes.setMinutesDocId(12L);
        assertEquals(Set.of(), messages(validMinutes));

        ScheduleMinutesRequest badDoc = new ScheduleMinutesRequest();
        badDoc.setMinutesDocId(0L);
        assertEquals(Set.of("纪要文档 id 不合法"), messages(badDoc));
    }

    @Test
    void meetingRoomConstraints() {
        assertEquals(Set.of(), messages(validRoomSave()));
        assertEquals(Set.of(), messages(validRoomUpdate()));

        MeetingRoomSaveRequest badNeedApproval = validRoomSave();
        badNeedApproval.setNeedApproval(2);
        assertEquals(Set.of("是否需要审批不合法"), messages(badNeedApproval));

        MeetingRoomSaveRequest halfOpen = validRoomSave();
        halfOpen.setOpenStart(LocalTime.of(9, 0));
        assertEquals(Set.of("开放时段必须成对填写或都留空"), messages(halfOpen));

        MeetingRoomSaveRequest inverted = validRoomSave();
        inverted.setOpenStart(LocalTime.of(18, 0));
        inverted.setOpenEnd(LocalTime.of(9, 0));
        assertEquals(Set.of("开放结束时刻必须晚于开始时刻"), messages(inverted));

        MeetingRoomUpdateRequest zeroId = validRoomUpdate();
        zeroId.setId(0L);
        assertEquals(Set.of("会议室不存在"), messages(zeroId));
    }

    @Test
    void meetingBookingConstraints() {
        assertEquals(Set.of(), messages(validBookingSave()));
        assertEquals(Set.of(), messages(validBookingResubmit()));

        MeetingBookingSaveRequest nullStart = validBookingSave();
        nullStart.setStartTime(null);
        assertEquals(Set.of("预约起止时间不能为空"), messages(nullStart));

        MeetingBookingSaveRequest nullEnd = validBookingSave();
        nullEnd.setEndTime(null);
        assertEquals(Set.of("预约起止时间不能为空"), messages(nullEnd));

        MeetingBookingSaveRequest reversed = validBookingSave();
        reversed.setEndTime(reversed.getStartTime().minusMinutes(30));
        assertEquals(Set.of("结束时间必须晚于开始时间"), messages(reversed));

        MeetingBookingSaveRequest crossDay = validBookingSave();
        crossDay.setEndTime(crossDay.getStartTime().plusDays(1).plusHours(1));
        assertEquals(Set.of("单次预约必须在同一自然日内"), messages(crossDay));

        // 止于次日 00:00 与服务层同一口径：属同一自然日。
        MeetingBookingSaveRequest nextMidnight = validBookingSave();
        nextMidnight.setStartTime(LocalDateTime.of(2026, 3, 10, 22, 0));
        nextMidnight.setEndTime(LocalDateTime.of(2026, 3, 11, 0, 0));
        assertEquals(Set.of(), messages(nextMidnight));

        MeetingBookingSaveRequest zeroRoom = validBookingSave();
        zeroRoom.setRoomId(0L);
        assertEquals(Set.of("会议室不存在"), messages(zeroRoom));

        MeetingBookingSaveRequest blankSubject = validBookingSave();
        blankSubject.setSubject(" ");
        assertEquals(Set.of("预约主题不能为空"), messages(blankSubject));

        MeetingBookingSaveRequest blankKey = validBookingSave();
        blankKey.setIdempotencyKey(" ");
        assertEquals(Set.of("提交标识不能为空"), messages(blankKey));

        MeetingBookingResubmitRequest zeroId = validBookingResubmit();
        zeroId.setId(0L);
        assertEquals(Set.of("预约不存在"), messages(zeroId));

        MeetingBookingQueryVo validQuery = new MeetingBookingQueryVo();
        validQuery.setStatus(1);
        validQuery.setRoomId(3L);
        validQuery.setBeginTime(LocalDateTime.of(2026, 3, 10, 9, 0));
        validQuery.setEndTime(LocalDateTime.of(2026, 3, 10, 10, 0));
        assertEquals(Set.of(), messages(validQuery));

        MeetingBookingQueryVo badStatus = new MeetingBookingQueryVo();
        badStatus.setStatus(0);
        assertEquals(Set.of("预约状态不合法"), messages(badStatus));

        MeetingBookingQueryVo zeroQueryRoom = new MeetingBookingQueryVo();
        zeroQueryRoom.setRoomId(0L);
        assertEquals(Set.of("会议室不存在"), messages(zeroQueryRoom));

        MeetingBookingQueryVo reversedRange = new MeetingBookingQueryVo();
        reversedRange.setBeginTime(LocalDateTime.of(2026, 3, 10, 10, 0));
        reversedRange.setEndTime(LocalDateTime.of(2026, 3, 10, 9, 0));
        assertEquals(Set.of("结束时间不能早于开始时间"), messages(reversedRange));
    }

    private static ScheduleEventSaveRequest validEventSave() {
        ScheduleEventSaveRequest request = new ScheduleEventSaveRequest();
        request.setTitle("日程");
        request.setStartTime(LocalDateTime.of(2026, 3, 10, 10, 0));
        request.setEndTime(LocalDateTime.of(2026, 3, 10, 11, 0));
        request.setAllDay(0);
        request.setVisibility(1);
        return request;
    }

    private static ScheduleEventUpdateRequest validEventUpdate() {
        ScheduleEventUpdateRequest request = new ScheduleEventUpdateRequest();
        request.setId(1L);
        request.setTitle("日程");
        request.setStartTime(LocalDateTime.of(2026, 3, 10, 10, 0));
        request.setEndTime(LocalDateTime.of(2026, 3, 10, 11, 0));
        request.setAllDay(0);
        request.setVisibility(1);
        return request;
    }

    private static MeetingRoomSaveRequest validRoomSave() {
        MeetingRoomSaveRequest request = new MeetingRoomSaveRequest();
        request.setName("会议室");
        request.setCapacity(8);
        request.setNeedApproval(0);
        return request;
    }

    private static MeetingRoomUpdateRequest validRoomUpdate() {
        MeetingRoomUpdateRequest request = new MeetingRoomUpdateRequest();
        request.setId(1L);
        request.setName("会议室");
        request.setCapacity(8);
        request.setNeedApproval(0);
        return request;
    }

    private static MeetingBookingSaveRequest validBookingSave() {
        MeetingBookingSaveRequest request = new MeetingBookingSaveRequest();
        request.setRoomId(3L);
        request.setSubject("预约");
        request.setStartTime(LocalDateTime.of(2026, 3, 10, 10, 0));
        request.setEndTime(LocalDateTime.of(2026, 3, 10, 11, 0));
        request.setIdempotencyKey("key-1");
        return request;
    }

    private static MeetingBookingResubmitRequest validBookingResubmit() {
        MeetingBookingResubmitRequest request = new MeetingBookingResubmitRequest();
        request.setId(1L);
        request.setRoomId(3L);
        request.setSubject("预约");
        request.setStartTime(LocalDateTime.of(2026, 3, 10, 10, 0));
        request.setEndTime(LocalDateTime.of(2026, 3, 10, 11, 0));
        request.setIdempotencyKey("key-1");
        return request;
    }

    private static Set<String> messages(Object request) {
        return VALIDATOR.validate(request).stream()
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.toSet());
    }
}
