package com.lautung.lingshu.oa.schedule.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import com.lautung.lingshu.oa.model.schedule.MeetingRoomBooking;
import com.lautung.lingshu.oa.model.schedule.ScheduleEvent;
import com.lautung.lingshu.oa.model.schedule.ScheduleEventAttendee;
import com.lautung.lingshu.oa.model.schedule.ScheduleVisibility;
import com.lautung.lingshu.oa.schedule.repository.MeetingBookingRepository;
import com.lautung.lingshu.oa.schedule.repository.MeetingRoomRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleEventAttendeeRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleEventRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleUserRepository;
import com.lautung.lingshu.oa.schedule.service.MeetingBookingService;
import com.lautung.lingshu.oa.schedule.service.ScheduleEventService;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleAttendeeResponseRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleAttendeeVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventAttendeeRowVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventQueryVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventUpdateRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleFreeBusyVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleMinutesRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleTodayVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleUserRefVo;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 个人/受邀日程实现（#390，ADR 0080 §2/§5/§6）。
 *
 * <p><b>时间表达</b>：半开区间 {@code [start_time, end_time)}，按服务器本地时间。{@code allDay = 1}
 * 时服务端把起止规范成起日 {@code 00:00:00} 至止日次日 {@code 00:00:00}，不额外冗余日期列；
 * 个人/会议日程都允许跨天。
 *
 * <p><b>受邀态与忙闲</b>：受邀三态（0 待确认 / 1 已接受 / 2 已拒绝）。只有「本人组织」或
 * 「本人已接受」且可见性非私有的日程计入他人忙闲；私有完全隐身、仅参与者只给时段。
 *
 * <p><b>联动</b>：日程与预约同事务创建；组织者改时间或取消时先释放旧占坑（审批中 201 拒绝，
 * 未开始的已生效同事务置取消），再按新时间重新占室。预约被拒绝/撤回时日程保留。
 */
@Service
public class ScheduleEventServiceImpl implements ScheduleEventService {

    private static final int ALL_DAY_YES = 1;
    private static final int MAX_SPAN_DAYS = 366;
    private static final int DEFAULT_RANGE_DAYS = 30;
    private static final int MAX_ATTENDEES = 50;

    private final ScheduleEventRepository eventRepository;

    private final ScheduleEventAttendeeRepository attendeeRepository;

    private final ScheduleUserRepository userRepository;

    private final MeetingBookingService bookingService;

    private final MeetingRoomRepository roomRepository;

    private final MeetingBookingRepository bookingRepository;

    private final TransactionTemplate transactions;

    public ScheduleEventServiceImpl(ScheduleEventRepository eventRepository,
                                   ScheduleEventAttendeeRepository attendeeRepository,
                                   ScheduleUserRepository userRepository,
                                   MeetingBookingService bookingService,
                                   MeetingRoomRepository roomRepository,
                                   MeetingBookingRepository bookingRepository,
                                   PlatformTransactionManager transactionManager) {
        this.eventRepository = eventRepository;
        this.attendeeRepository = attendeeRepository;
        this.userRepository = userRepository;
        this.bookingService = bookingService;
        this.roomRepository = roomRepository;
        this.bookingRepository = bookingRepository;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    // ------------------------------------------------------------------
    // 读
    // ------------------------------------------------------------------

    @Override
    public List<ScheduleEventVo> mine(Long userId, ScheduleEventQueryVo query) {
        LocalDate beginDate = query == null || query.getBeginDate() == null
                ? LocalDate.now() : query.getBeginDate();
        LocalDate endDate = query == null || query.getEndDate() == null
                ? plusDaysGuarded(beginDate, DEFAULT_RANGE_DAYS) : query.getEndDate();
        if (endDate.isBefore(beginDate)) {
            throw new BusinessException(201, "结束日期不能早于开始日期");
        }
        // #510（中 60）：查询跨度上限，避免无限区间拖垮区间查询。
        if (ChronoUnit.DAYS.between(beginDate, endDate) > MAX_SPAN_DAYS) {
            throw new BusinessException(201, "查询日期跨度不能超过 366 天");
        }
        LocalDate endExclusive = plusDaysGuarded(endDate, 1);
        List<ScheduleEvent> rows = eventRepository.listMine(
                userId, beginDate.atStartOfDay(), endExclusive.atStartOfDay());
        return assemble(rows, userId);
    }

    @Override
    public ScheduleEventVo detail(Long userId, Long id) {
        ScheduleEvent event = requireReadable(userId, id);
        return assemble(List.of(event), userId).get(0);
    }

    @Override
    public ScheduleFreeBusyVo freeBusy(Long viewerUserId, Long userId, LocalDate date) {
        if (userId == null) {
            throw new BusinessException(201, "请选择要查看忙闲的同事");
        }
        LocalDate day = date == null ? LocalDate.now() : date;
        // #510（低 229e）：先算次日零点，LocalDate.MAX 不再溢出成 500。
        LocalDate endExclusive = plusDaysGuarded(day, 1);
        ScheduleUserRefVo target = userIdsOf(List.of(userId)).get(userId);
        if (target == null) {
            throw new BusinessException(201, "该同事不存在");
        }
        List<ScheduleEvent> rows = eventRepository.listBusy(
                userId, day.atStartOfDay(), endExclusive.atStartOfDay());

        ScheduleFreeBusyVo vo = new ScheduleFreeBusyVo();
        vo.setUserId(userId);
        vo.setDisplayName(target.getDisplayName());
        boolean self = userId.equals(viewerUserId);
        for (ScheduleEvent event : rows) {
            ScheduleFreeBusyVo.BusySlot slot = new ScheduleFreeBusyVo.BusySlot();
            slot.setEventId(event.getId());
            slot.setStartTime(event.getStartTime());
            slot.setEndTime(event.getEndTime());
            slot.setAllDay(event.getAllDay());
            // 私有不出现在 selectBusy；本人视角与全员公开才给标题，其余只给时段。
            slot.setTitle(self || Integer.valueOf(ScheduleVisibility.PUBLIC).equals(event.getVisibility())
                    ? event.getTitle() : null);
            vo.getBusy().add(slot);
        }
        return vo;
    }

    @Override
    public ScheduleTodayVo today(Long userId) {
        LocalDate day = LocalDate.now();
        LocalDateTime begin = day.atStartOfDay();
        LocalDateTime end = plusDaysGuarded(day, 1).atStartOfDay();

        ScheduleTodayVo vo = new ScheduleTodayVo();
        vo.setDate(day);
        List<ScheduleEvent> todayRows = eventRepository.listMine(userId, begin, end);
        vo.setEvents(assemble(todayRows, userId));
        vo.setPendingInvites(assemble(
                eventRepository.listPendingInvites(userId, LocalDateTime.now()), userId));
        return vo;
    }

    @Override
    public List<ScheduleUserRefVo> colleagueOptions() {
        return userRepository.listEnabledUserRefs();
    }

    // ------------------------------------------------------------------
    // 写
    // ------------------------------------------------------------------

    @Override
    public ScheduleEventVo create(Long userId, ScheduleEventSaveRequest request) {
        Window window = normalizeWindow(request.getStartTime(), request.getEndTime(),
                request.getAllDay());
        int visibility = requireVisibility(request.getVisibility());
        String title = requireTitle(request.getTitle());
        List<Long> attendeeIds = normalizeAttendees(request.getAttendeeUserIds(), userId);
        if (request.getRoomId() != null) {
            if (!StringUtils.hasText(request.getClientRequestId())) {
                throw new BusinessException(201, "提交标识不能为空");
            }
            // 同键重放先于落日程（#510）：首次带会议室建日程成功后重试直接返回原日程，
            // 不再重复插日程/撞预约唯一键；跨路径撞键（预约未关联日程）命名 201 拒绝（#505）。
            Long replayEventId = replayEventIdOf(userId, request.getClientRequestId());
            if (replayEventId != null) {
                return detail(userId, replayEventId);
            }
        }
        Long eventId;
        try {
            eventId = transactions.execute(status -> insertEvent(userId, request, window, visibility,
                    title, attendeeIds));
        } catch (DuplicateKeyException conflict) {
            Long replayEventId = request.getRoomId() == null ? null
                    : replayEventIdOf(userId, request.getClientRequestId());
            if (replayEventId != null) {
                return detail(userId, replayEventId);
            }
            throw new BusinessException(201, "提交标识已被使用");
        }
        return detail(userId, eventId);
    }

    /** 新建的事务体：会议室非空时首条 DB 语句即锁室（room → event 顺序），再落日程与预约。 */
    private Long insertEvent(Long userId, ScheduleEventSaveRequest request, Window window,
                             int visibility, String title, List<Long> attendeeIds) {
        if (request.getRoomId() != null) {
            MeetingRoom room = bookingService.lockRoomRow(request.getRoomId());
            // 锁内复核同键重放（#510）：并发同键的第二路拿到会议室锁后看到赢家的预约，
            // 直接返回其日程 id，不落第二条日程；若同键预约未关联日程（跨路径撞键，#505）
            // 明确 201 拒绝，绝不新建日程后静默返回。
            Long replayEventId = replayEventIdOf(userId, request.getClientRequestId());
            if (replayEventId != null) {
                return replayEventId;
            }
            bookingService.requireRoomBookable(room);
        }
        requireAttendeesExist(attendeeIds);

        ScheduleEvent event = new ScheduleEvent();
        event.setTitle(title);
        event.setOrganizerUserId(userId);
        event.setStartTime(window.start());
        event.setEndTime(window.end());
        event.setAllDay(window.allDay());
        event.setVisibility(visibility);
        event.setLocation(trimToNull(request.getLocation()));
        event.setDescription(trimToNull(request.getDescription()));
        event.setStatus(ScheduleVisibility.EVENT_ACTIVE);
        eventRepository.save(event);
        insertAttendees(event.getId(), attendeeIds);

        if (request.getRoomId() != null) {
            bookingService.createForEvent(userId, event.getId(), request.getRoomId(), title,
                    window.start(), window.end(), request.getClientRequestId());
        }
        return event.getId();
    }

    @Override
    public ScheduleEventVo update(Long userId, ScheduleEventUpdateRequest request) {
        Window window = normalizeWindow(request.getStartTime(), request.getEndTime(),
                request.getAllDay());
        int visibility = requireVisibility(request.getVisibility());
        String title = requireTitle(request.getTitle());
        // 受邀人 null = 本次不改受邀名单；非 null（含空列表）= 整批替换。
        List<Long> attendeeIds = request.getAttendeeUserIds() == null
                ? null : normalizeAttendees(request.getAttendeeUserIds(), userId);
        // 事务外只读预校验（#398 HIGH-2）：非组织者在这里就被「只有组织者可以修改」挡住，
        // 拿不到「会议室已停用/不存在」这类探测信息，也不会白占行锁。
        requireOrganizer(userId, request.getId());
        try {
            transactions.executeWithoutResult(status -> applyUpdate(userId, request, window, visibility,
                    title, attendeeIds));
        } catch (DuplicateKeyException conflict) {
            Long replayEventId = request.getRoomId() == null ? null
                    : replayEventIdOf(userId, request.getClientRequestId());
            if (replayEventId == null || !replayEventId.equals(request.getId())) {
                throw new BusinessException(201, "提交标识已被使用");
            }
        }
        return detail(userId, request.getId());
    }

    /**
     * 改期/换室的事务体（#398 HIGH-2，CODING_STANDARDS 并发节）。
     *
     * <p>首条 DB 语句是行锁（目标会议室非空时先锁会议室，保持 room → event 的全局顺序；
     * 否则直接锁日程行），锁后再重读、复核组织者权限并重新计算「时间/会议室是否变了」。
     * 先做普通 SELECT 再 FOR UPDATE 会让 InnoDB {@code REPEATABLE READ} 提前定格读视图，
     * 后续判重读旧快照、两次并发改期双双通过。
     */
    private void applyUpdate(Long userId, ScheduleEventUpdateRequest request, Window window,
                             int visibility, String title, List<Long> attendeeIds) {
        MeetingRoom targetRoom = request.getRoomId() == null
                ? null : bookingService.lockRoomRow(request.getRoomId());
        ScheduleEvent event = requireOrganizerForUpdate(userId, request.getId());
        if (attendeeIds != null) {
            requireAttendeesExist(attendeeIds);
        }

        boolean timeChanged = !window.start().equals(event.getStartTime())
                || !window.end().equals(event.getEndTime());
        Long currentRoomId = currentRoomIdOf(event.getId());
        // 目标会议室与现有会议室不同即算「改会议室」，包含「清空会议室」（roomId == null）：
        // 只判 request.getRoomId() != null 会让清空动作既不释放旧占坑，也不触发后续重建。
        boolean roomChanged = !Objects.equals(request.getRoomId(), currentRoomId);
        boolean needsBooking = request.getRoomId() != null
                && (timeChanged || roomChanged || currentRoomId == null);
        // 启用态只在「真要占室」时校验（#398）：只改标题/受邀人时原会议室已被停用不该报错。
        if (needsBooking) {
            bookingService.requireRoomBookable(targetRoom);
        }

        // 先释放旧占坑：审批中 201 拒绝（单据不反写审批），未开始的已生效同事务取消。
        if (timeChanged || roomChanged) {
            bookingService.releaseForEvent(event.getId(), userId, "日程改期释放");
        }

        // 显式 set + 状态/组织者 CAS（#398）：updateById 会跳过 null 字段（清不掉地点/说明），
        // 也不带 status 条件，会与并发 cancel 竞态把已取消日程写回 1。
        ScheduleEvent fields = new ScheduleEvent();
        fields.setTitle(title);
        fields.setStartTime(window.start());
        fields.setEndTime(window.end());
        fields.setAllDay(window.allDay());
        fields.setVisibility(visibility);
        fields.setLocation(trimToNull(request.getLocation()));
        fields.setDescription(trimToNull(request.getDescription()));
        boolean updated = eventRepository.updateForReschedule(event.getId(), userId, fields);
        if (!updated) {
            throw new BusinessException(201, "日程状态已变化，请刷新后重试");
        }

        // 改时间 → 受邀人整批重置为待确认；改人 → 差集删/增并重置新增行。
        if (timeChanged) {
            resetAttendees(event.getId());
        }
        if (attendeeIds != null) {
            syncAttendees(event.getId(), attendeeIds);
        }

        if (needsBooking) {
            bookingService.createForEvent(userId, event.getId(), request.getRoomId(), title,
                    window.start(), window.end(), request.getClientRequestId());
        }
    }

    @Override
    public void cancel(Long userId, Long id) {
        transactions.executeWithoutResult(status -> {
            // 首条 DB 语句即行锁（#398）：与改期/并发取消串行，避免读到旧状态后重复释放。
            ScheduleEvent event = requireOrganizerForUpdate(userId, id);
            bookingService.releaseForEvent(event.getId(), userId, "日程取消释放");
            if (!eventRepository.cancelIfActive(event.getId(), userId)) {
                throw new BusinessException(201, "日程状态已变化，请刷新后重试");
            }
        });
    }

    @Override
    @Transactional
    public ScheduleEventVo respond(Long userId, Long id, ScheduleAttendeeResponseRequest request) {
        int response = request == null ? -1 : requireResponse(request.getResponseStatus());
        // 先判存在与受邀资格以保留既有错误文案，再做可读校验（#508）：私有日程对受邀人
        // 不可读，响应邀请一律按「日程不存在」拒绝，且不写回响应态。
        ScheduleEvent event = requireAlive(id);
        ScheduleEventAttendee attendee = attendeeRepository.findByEventAndUser(id, userId)
                .orElseThrow(() -> new BusinessException(201, "你不是该日程的受邀人"));
        requireReadable(event, userId);
        attendee.setResponseStatus(response);
        attendee.setRespondedAt(LocalDateTime.now());
        attendeeRepository.updateById(attendee);
        return assemble(List.of(event), userId).get(0);
    }

    @Override
    public ScheduleEventVo saveMinutes(Long userId, Long id, ScheduleMinutesRequest request) {
        transactions.executeWithoutResult(status -> {
            // 首条 DB 语句即行锁（#398），与改期/取消串行。
            ScheduleEvent event = requireAliveForUpdate(id);
            if (!canEditMinutes(event, userId)) {
                throw new BusinessException(201, "只有组织者或已接受的受邀人可以补纪要");
            }
            // 显式 set：updateById 的 NOT_NULL 策略会跳过 null，清空纪要/解除文档关联失效（#398）。
            eventRepository.updateMinutes(event.getId(),
                    trimToNull(request == null ? null : request.getSummary()),
                    request == null ? null : request.getMinutesDocId());
        });
        return detail(userId, id);
    }

    // ------------------------------------------------------------------
    // 校验
    // ------------------------------------------------------------------

    /**
     * 时间窗口。
     *
     * <p><b>全天（{@code allDay = 1}）的入参契约</b>（#398 明确，ADR 0080 §2）：客户端传
     * <em>止日次日 {@code 00:00:00}</em> 作为 {@code endTime}（见 {@code web/src/config/schedule.ts}
     * 的 {@code eventPayload}），因此 {@code [D1 00:00, D2 00:00)} 就是 D1..D2-1 共 N 天。
     * 为兼容「止日 + 任意时刻」的旧调用（如 {@code D1 09:30 ~ D1 18:00}），非零点的 {@code end}
     * 按「止日」处理、+1 天；零点的 {@code end} 不再 +1。
     *
     * <p>规范化后区间为空（如单天全天只给了 {@code [D 00:00, D 00:00]}）时给出全天专用文案——
     * 复用「结束时间必须晚于开始时间」会让前端提示与用户操作（选日期）对不上。
     */
    private static Window normalizeWindow(LocalDateTime start, LocalDateTime end, Integer allDay) {
        if (start == null || end == null) {
            throw new BusinessException(201, "日程起止时间不能为空");
        }
        int allDayFlag = allDay == null ? 0 : allDay;
        if (allDayFlag != 0 && allDayFlag != ALL_DAY_YES) {
            throw new BusinessException(201, "是否全天不合法");
        }
        LocalDateTime startTime;
        LocalDateTime endTime;
        if (allDayFlag == ALL_DAY_YES) {
            startTime = start.toLocalDate().atStartOfDay();
            LocalDate endDate = end.toLocalTime().equals(LocalTime.MIDNIGHT)
                    ? end.toLocalDate() : plusDaysGuarded(end.toLocalDate(), 1);
            endTime = endDate.atStartOfDay();
            if (!endTime.isAfter(startTime)) {
                throw new BusinessException(201, "全天日程至少覆盖一天，结束时间需为次日 00:00:00");
            }
        } else {
            startTime = start;
            endTime = end;
            if (!endTime.isAfter(startTime)) {
                throw new BusinessException(201, "结束时间必须晚于开始时间");
            }
        }
        if (ChronoUnit.DAYS.between(startTime.toLocalDate(), endTime.toLocalDate()) > MAX_SPAN_DAYS) {
            throw new BusinessException(201, "单次日程跨度不能超过 366 天");
        }
        return new Window(startTime, endTime, allDayFlag);
    }

    /**
     * 按提交标识解析可重放的日程 id：不存在返回 {@code null}；存在但预约未关联日程
     * （跨路径同键，#505）命名 201 拒绝，避免把旧预约当成当前日程的重放。
     */
    private Long replayEventIdOf(Long userId, String clientRequestId) {
        MeetingRoomBooking replay = bookingService.findReplayBooking(userId, clientRequestId)
                .orElse(null);
        if (replay == null) {
            return null;
        }
        if (replay.getEventId() == null) {
            throw new BusinessException(201, "提交标识已被使用");
        }
        return replay.getEventId();
    }

    /** 日期加减的边界安全写法：极端日期溢出翻成命名 201，不让 DateTimeException 漏成 500。 */
    private static LocalDate plusDaysGuarded(LocalDate date, long days) {
        try {
            return date.plusDays(days);
        } catch (DateTimeException overflow) {
            throw new BusinessException(201, "日期超出支持范围");
        }
    }

    private static String requireTitle(String raw) {
        String title = raw == null ? null : raw.trim();
        if (!StringUtils.hasText(title)) {
            throw new BusinessException(201, "日程主题不能为空");
        }
        return title;
    }

    private static int requireVisibility(Integer raw) {
        int visibility = raw == null ? ScheduleVisibility.PARTICIPANTS : raw;
        if (!ScheduleVisibility.isValidVisibility(visibility)) {
            throw new BusinessException(201, "日程可见性不合法");
        }
        return visibility;
    }

    private static int requireResponse(Integer raw) {
        if (!ScheduleVisibility.isValidResponse(raw)) {
            throw new BusinessException(201, "响应状态不合法");
        }
        return raw;
    }

    /** 受邀人去空、去重、剔除组织者。 */
    private static List<Long> normalizeAttendees(List<Long> raw, Long organizerUserId) {
        Set<Long> ids = new LinkedHashSet<>();
        if (raw != null) {
            for (Long id : raw) {
                if (id != null && !id.equals(organizerUserId)) {
                    ids.add(id);
                }
            }
        }
        if (ids.size() > MAX_ATTENDEES) {
            throw new BusinessException(201, "单次日程受邀人不能超过 50 人");
        }
        return new ArrayList<>(ids);
    }

    private void requireAttendeesExist(List<Long> attendeeIds) {
        if (attendeeIds.isEmpty()) {
            return;
        }
        Map<Long, ScheduleUserRefVo> found = userIdsOf(attendeeIds);
        for (Long id : attendeeIds) {
            if (!found.containsKey(id)) {
                throw new BusinessException(201, "受邀人不存在：" + id);
            }
        }
    }

    private ScheduleEvent requireReadable(Long userId, Long id) {
        return requireReadable(requireAlive(id), userId);
    }

    private ScheduleEvent requireReadable(ScheduleEvent event, Long userId) {
        if (userId != null && userId.equals(event.getOrganizerUserId())) {
            return event;
        }
        if (Integer.valueOf(ScheduleVisibility.PUBLIC).equals(event.getVisibility())) {
            return event;
        }
        if (userId != null && Integer.valueOf(ScheduleVisibility.PARTICIPANTS)
                .equals(event.getVisibility()) && isAttendee(event.getId(), userId)) {
            return event;
        }
        // 私有日程只有组织者可见；其余一律按不存在处理，不泄露存在性。
        throw new BusinessException(201, "日程不存在");
    }

    private ScheduleEvent requireAlive(Long id) {
        if (id == null) {
            throw new BusinessException(201, "日程不存在");
        }
        ScheduleEvent event = eventRepository.getById(id);
        if (event == null
                || !Integer.valueOf(ScheduleVisibility.EVENT_ACTIVE).equals(event.getStatus())) {
            throw new BusinessException(201, "日程不存在");
        }
        return event;
    }

    private ScheduleEvent requireAliveForUpdate(Long id) {
        if (id == null) {
            throw new BusinessException(201, "日程不存在");
        }
        ScheduleEvent event = eventRepository.findForUpdate(id).orElse(null);
        if (event == null
                || !Integer.valueOf(ScheduleVisibility.EVENT_ACTIVE).equals(event.getStatus())) {
            throw new BusinessException(201, "日程不存在");
        }
        return event;
    }

    /** 组织者复核（锁定读）：改期/取消的事务内首条 DB 语句，锁后重读即最新状态。 */
    private ScheduleEvent requireOrganizerForUpdate(Long userId, Long id) {
        ScheduleEvent event = requireAliveForUpdate(id);
        if (!userId.equals(event.getOrganizerUserId())) {
            throw new BusinessException(201, "只有组织者可以修改或取消日程");
        }
        return event;
    }

    private ScheduleEvent requireOrganizer(Long userId, Long id) {
        ScheduleEvent event = requireAlive(id);
        if (!userId.equals(event.getOrganizerUserId())) {
            throw new BusinessException(201, "只有组织者可以修改或取消日程");
        }
        return event;
    }

    private boolean isAttendee(Long eventId, Long userId) {
        return attendeeRepository.existsByEventAndUser(eventId, userId);
    }

    /** 纪要写权：组织者，或响应态为已接受的受邀人。 */
    private boolean canEditMinutes(ScheduleEvent event, Long userId) {
        if (userId == null) {
            return false;
        }
        if (userId.equals(event.getOrganizerUserId())) {
            return true;
        }
        return attendeeRepository.existsAccepted(event.getId(), userId);
    }

    // ------------------------------------------------------------------
    // 受邀人写
    // ------------------------------------------------------------------

    private void insertAttendees(Long eventId, List<Long> attendeeIds) {
        for (Long attendeeId : attendeeIds) {
            ScheduleEventAttendee row = new ScheduleEventAttendee();
            row.setEventId(eventId);
            row.setUserId(attendeeId);
            row.setResponseStatus(ScheduleVisibility.RESPONSE_PENDING);
            attendeeRepository.save(row);
        }
    }

    /** 改起止时间：所有受邀人重置为待确认并清响应时间（ADR 0080 §2）。 */
    private void resetAttendees(Long eventId) {
        attendeeRepository.resetToPending(eventId);
    }

    /** 受邀人差集：删掉不再受邀的，补上新增的（新增行是待确认）。 */
    private void syncAttendees(Long eventId, List<Long> attendeeIds) {
        List<ScheduleEventAttendee> existing = attendeeRepository.listByEventId(eventId);
        Set<Long> keep = new LinkedHashSet<>(attendeeIds);
        for (ScheduleEventAttendee row : existing) {
            if (!keep.contains(row.getUserId())) {
                attendeeRepository.removeById(row.getId());
            } else {
                keep.remove(row.getUserId());
            }
        }
        insertAttendees(eventId, new ArrayList<>(keep));
    }

    /** 日程当前仍占用的预约所属会议室；没有占坑返回 null。 */
    private Long currentRoomIdOf(Long eventId) {
        for (MeetingBookingVo booking : bookingService.listByEvent(eventId)) {
            if (Integer.valueOf(1).equals(booking.getStatus())
                    || Integer.valueOf(2).equals(booking.getStatus())) {
                return booking.getRoomId();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 装配
    // ------------------------------------------------------------------

    private List<ScheduleEventVo> assemble(List<ScheduleEvent> rows, Long viewerUserId) {
        if (rows.isEmpty()) {
            return new ArrayList<>();
        }
        Set<Long> eventIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        Set<Long> roomIds = new LinkedHashSet<>();
        for (ScheduleEvent row : rows) {
            eventIds.add(row.getId());
            userIds.add(row.getOrganizerUserId());
        }
        Map<Long, List<ScheduleAttendeeVo>> attendeesByEvent = new HashMap<>();
        for (ScheduleEventAttendeeRowVo row : attendeeRepository.listRowsByEventIds(eventIds)) {
            ScheduleAttendeeVo vo = new ScheduleAttendeeVo();
            vo.setUserId(row.getUserId());
            vo.setDisplayName(row.getDisplayName());
            vo.setResponseStatus(row.getResponseStatus());
            vo.setRespondedAt(row.getRespondedAt());
            attendeesByEvent.computeIfAbsent(row.getEventId(), key -> new ArrayList<>()).add(vo);
            userIds.add(row.getUserId());
        }
        Map<Long, MeetingBookingVo> bookingByEvent = new HashMap<>();
        for (MeetingBookingVo booking : bookingsOf(eventIds)) {
            // 一个日程可能有多次尝试（拒绝后重提），取 id 最大的那条作为当前真相。
            bookingByEvent.putIfAbsent(booking.getEventId(), booking);
            if (booking.getRoomId() != null) {
                roomIds.add(booking.getRoomId());
            }
        }
        Map<Long, ScheduleUserRefVo> users = userIdsOf(userIds);
        Map<Long, String> roomNames = roomNames(roomIds);

        List<ScheduleEventVo> result = new ArrayList<>(rows.size());
        for (ScheduleEvent row : rows) {
            ScheduleEventVo vo = new ScheduleEventVo();
            vo.setId(row.getId());
            vo.setTitle(row.getTitle());
            vo.setOrganizerUserId(row.getOrganizerUserId());
            ScheduleUserRefVo organizer = users.get(row.getOrganizerUserId());
            vo.setOrganizerName(organizer == null ? null : organizer.getDisplayName());
            vo.setStartTime(row.getStartTime());
            vo.setEndTime(row.getEndTime());
            vo.setAllDay(row.getAllDay());
            vo.setVisibility(row.getVisibility());
            vo.setStatus(row.getStatus());
            List<ScheduleAttendeeVo> attendees = attendeesByEvent.getOrDefault(
                    row.getId(), new ArrayList<>());
            boolean organizerSelf = viewerUserId != null
                    && viewerUserId.equals(row.getOrganizerUserId());
            Integer myResponse = attendees.stream()
                    .filter(attendee -> viewerUserId != null
                            && viewerUserId.equals(attendee.getUserId()))
                    .map(ScheduleAttendeeVo::getResponseStatus)
                    .findFirst()
                    .orElse(null);
            // 可见性裁剪唯一 owner（#508/#505）：SQL 只返回原列，本处统一做投影。私有日程只有
            // 组织者本人可读，受邀人只保留主题/时间/组织者等基础字段；全员公开/仅参与者日程对
            // 非组织者且非受邀人只返回约定公开字段（标题/时间/组织者）。两类受限视图都不下发
            // 地点/说明/纪要/文档关联/受邀人名单/关联预约。
            boolean restricted = !organizerSelf
                    && (Integer.valueOf(ScheduleVisibility.PRIVATE).equals(row.getVisibility())
                    || myResponse == null);
            vo.setMyResponse(myResponse);
            vo.setCanEdit(organizerSelf);
            if (restricted) {
                vo.setAttendees(null);
                vo.setCanEditMinutes(false);
                result.add(vo);
                continue;
            }
            vo.setLocation(row.getLocation());
            vo.setDescription(row.getDescription());
            vo.setSummary(row.getSummary());
            vo.setMinutesDocId(row.getMinutesDocId());
            vo.setAttendees(attendees);
            vo.setCanEditMinutes(organizerSelf
                    || Integer.valueOf(ScheduleVisibility.RESPONSE_ACCEPTED).equals(myResponse));
            MeetingBookingVo booking = bookingByEvent.get(row.getId());
            if (booking != null) {
                ScheduleEventVo.LinkedBooking linked = new ScheduleEventVo.LinkedBooking();
                linked.setId(booking.getId());
                linked.setRoomId(booking.getRoomId());
                linked.setRoomName(roomNames.get(booking.getRoomId()));
                linked.setStatus(booking.getStatus());
                vo.setLinkedBooking(linked);
            }
            result.add(vo);
        }
        return result;
    }

    /** 一批日程的预约（含终态），按 id 降序，装配时取每个日程的第一条。 */
    private List<MeetingBookingVo> bookingsOf(Set<Long> eventIds) {
        if (eventIds.isEmpty()) {
            return List.of();
        }
        List<MeetingRoomBooking> rows = bookingRepository.listByEventIds(eventIds);
        List<MeetingBookingVo> result = new ArrayList<>(rows.size());
        for (MeetingRoomBooking row : rows) {
            MeetingBookingVo vo = new MeetingBookingVo();
            vo.setId(row.getId());
            vo.setEventId(row.getEventId());
            vo.setRoomId(row.getRoomId());
            vo.setStatus(row.getStatus());
            result.add(vo);
        }
        return result;
    }

    private Map<Long, ScheduleUserRefVo> userIdsOf(java.util.Collection<Long> ids) {
        Map<Long, ScheduleUserRefVo> map = new HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return map;
        }
        for (ScheduleUserRefVo ref : userRepository.listUserRefs(ids)) {
            map.put(ref.getId(), ref);
        }
        return map;
    }

    private Map<Long, String> roomNames(Set<Long> roomIds) {
        Map<Long, String> names = new HashMap<>();
        if (roomIds.isEmpty()) {
            return names;
        }
        for (MeetingRoom room : roomRepository.listByIds(roomIds)) {
            names.put(room.getId(), room.getName());
        }
        return names;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 规范化后的时间窗口。 */
    private record Window(LocalDateTime start, LocalDateTime end, int allDay) {
    }
}
