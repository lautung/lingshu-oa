package com.lautung.lingshu.oa.schedule.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.schedule.MeetingBookingStatus;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import com.lautung.lingshu.oa.model.schedule.MeetingRoomBooking;
import com.lautung.lingshu.oa.model.schedule.ScheduleBusinessTypes;
import com.lautung.lingshu.oa.model.schedule.ScheduleEvent;
import com.lautung.lingshu.oa.model.schedule.ScheduleVisibility;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.process.business.BusinessApprovalStarter;
import com.lautung.lingshu.oa.schedule.repository.MeetingBookingRepository;
import com.lautung.lingshu.oa.schedule.repository.MeetingRoomRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleEventRepository;
import com.lautung.lingshu.oa.schedule.repository.ScheduleUserRepository;
import com.lautung.lingshu.oa.schedule.service.MeetingBookingService;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalStart;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingQueryVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingResubmitRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingSlotVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingDayTimelineVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleUserRefVo;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 会议室预约实现（#389，ADR 0080 §4/§5/§6）。
 *
 * <p><b>并发防重的形状</b>：创建与重提都在 {@code REQUIRES_NEW} 事务里先
 * {@code SELECT ... FOR UPDATE} 锁会议室行，再按半开区间判重。锁在事务内、判重紧随其后，
 * 所以「两个请求同时通过判重」被串行化掉。若只判重不加锁，H2 的 READ COMMITTED 也会双双通过。
 *
 * <p><b>占坑语义</b>：{@code need_approval = 0} 直入已生效；{@code = 1} 入审批中（已计入占用）
 * 并起审批。模板映射缺失或未发布时 201 回滚——不留半截占位行。
 *
 * <p><b>脱敏</b>：办事时间轴对他人只给「已占用 + 预约人 + 起止 + 状态」，只有当本人是关联日程
 * 组织者/已接受受邀人，或关联日程全员公开时才给真实主题。
 */
@Service
public class MeetingBookingServiceImpl implements MeetingBookingService {

    private static final int ROOM_ENABLED = 1;

    private final MeetingBookingRepository bookingRepository;

    private final MeetingRoomRepository roomRepository;

    private final ScheduleEventRepository eventRepository;

    private final ScheduleUserRepository userRepository;

    private final BusinessApprovalStarter approvalStarter;

    private final BusinessApprovalReader approvalReader;

    private final TransactionTemplate transactions;

    public MeetingBookingServiceImpl(MeetingBookingRepository bookingRepository,
                                     MeetingRoomRepository roomRepository,
                                     ScheduleEventRepository eventRepository,
                                     ScheduleUserRepository userRepository,
                                     BusinessApprovalStarter approvalStarter,
                                     BusinessApprovalReader approvalReader,
                                     PlatformTransactionManager transactionManager) {
        this.bookingRepository = bookingRepository;
        this.roomRepository = roomRepository;
        this.eventRepository = eventRepository;
        this.userRepository = userRepository;
        this.approvalStarter = approvalStarter;
        this.approvalReader = approvalReader;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ------------------------------------------------------------------
    // 办事面读
    // ------------------------------------------------------------------

    @Override
    public MeetingDayTimelineVo timeline(Long viewerUserId, LocalDate date) {
        LocalDate day = date == null ? LocalDate.now() : date;
        LocalDateTime dayStart = day.atStartOfDay();
        LocalDateTime dayEnd = plusDaysGuarded(day, 1).atStartOfDay();

        List<MeetingRoom> rooms = roomRepository.listOrdered();
        // 全天占用段一次取完再按室分组：逐室查询 + 每槽再查预约/日程/受邀是 N+1
        // （一个工作日的多室时间轴会打出三倍于槽数的查询）。脱敏判定所需字段随行带出。
        Map<Long, List<MeetingBookingSlotVo>> slotsByRoom = new HashMap<>();
        for (MeetingBookingSlotVo slot : bookingRepository.listSlotsForDay(
                viewerUserId, dayStart, dayEnd)) {
            slotsByRoom.computeIfAbsent(slot.getRoomId(), key -> new ArrayList<>()).add(slot);
        }
        MeetingDayTimelineVo timeline = new MeetingDayTimelineVo();
        timeline.setDate(day);
        for (MeetingRoom room : rooms) {
            MeetingDayTimelineVo.RoomLine line = new MeetingDayTimelineVo.RoomLine();
            line.setRoomId(room.getId());
            line.setRoomName(room.getName());
            line.setStatus(room.getStatus());
            line.setCapacity(room.getCapacity());
            line.setOpenStart(room.getOpenStart());
            line.setOpenEnd(room.getOpenEnd());
            line.setNeedApproval(room.getNeedApproval());
            // 停用会议室的既有预约仍展示（ADR 0080 §3：不自动取消）。
            for (MeetingBookingSlotVo slot : slotsByRoom.getOrDefault(room.getId(), List.of())) {
                boolean mine = viewerUserId != null && viewerUserId.equals(slot.getApplicantUserId());
                slot.setMine(mine);
                slot.setSubject(subjectForViewer(slot, viewerUserId, mine));
                line.getSlots().add(slot);
            }
            timeline.getRooms().add(line);
        }
        return timeline;
    }

    @Override
    public List<MeetingBookingVo> myBookings(Long applicantUserId) {
        return assemble(bookingRepository.listByApplicant(applicantUserId));
    }

    // ------------------------------------------------------------------
    // 办事面写
    // ------------------------------------------------------------------

    @Override
    public MeetingBookingVo create(Long applicantUserId, MeetingBookingSaveRequest request) {
        return submitNew(applicantUserId, request);
    }

    @Override
    public MeetingBookingVo resubmit(Long applicantUserId, MeetingBookingResubmitRequest request) {
        MeetingRoomBooking existing = requireOwn(applicantUserId, request.getId());
        // 同键重放要先于「状态可重提」判定（#398）：第一次重提成功后状态已回到「审批中」，
        // 再次重放同一提交键时若先判状态，会被「预约当前状态不能重提」打成 201。
        String idempotencyKey = requireIdempotencyKey(request.getIdempotencyKey());
        Long replayedId = approvalReader.inFlightBusinessIdByKey(
                ScheduleBusinessTypes.ROOM_BOOKING, applicantUserId, idempotencyKey);
        if (replayedId != null) {
            return assembleOne(replayedId, applicantUserId);
        }
        MeetingBookingStatus status = MeetingBookingStatus.fromCode(existing.getStatus());
        if (status == null || !status.isSubmittable()) {
            throw new BusinessException(201, "预约当前状态不能重提");
        }
        validateWindowShape(request.getStartTime(), request.getEndTime());
        return submitExisting(applicantUserId, existing, request, idempotencyKey);
    }

    @Override
    @Transactional
    public MeetingBookingVo cancelByApplicant(Long applicantUserId, Long id) {
        MeetingRoomBooking booking = requireOwn(applicantUserId, id);
        MeetingBookingStatus status = MeetingBookingStatus.fromCode(booking.getStatus());
        if (status != MeetingBookingStatus.ACTIVE) {
            throw new BusinessException(201, "只有已生效的预约可以由预约人取消");
        }
        requireNotStarted(booking);
        cancel(booking, applicantUserId, "预约人取消");
        return assembleOne(booking.getId(), applicantUserId);
    }

    /**
     * 新建：一个 REQUIRES_NEW 事务里「锁会议室 → 校验/判重 → 落行 →（需审批时）起审批」。
     *
     * <p>唯一索引冲突（同键重放）在事务回滚后于事务外重读：只有同一单据的同一在途提交才返回原行；
     * 认不出（不同键、或键已落在完成的提交上）由这里按 201 命名拒绝，不能漏成全局 500
     * （ADR 0032/0067，#389）。
     */
    private MeetingBookingVo submitNew(Long applicantUserId, MeetingBookingSaveRequest request) {
        String idempotencyKey = requireIdempotencyKey(request.getIdempotencyKey());
        // 同键重放必须先于判重与静态时段校验（#398/#510）：免审直入与需审批两条路径都以
        // meeting_room_booking.idempotency_key 为唯一真相，重试返回第一次那条预约。
        MeetingRoomBooking replay = bookingRepository
                .findByApplicantAndIdempotencyKey(applicantUserId, idempotencyKey).orElse(null);
        if (replay != null) {
            return assembleOne(replay.getId(), applicantUserId);
        }
        // 兼容迁移前已起审批、尚未回写提交键的历史行（ADR 0032/0067）：同键在途仍按重放返回。
        Long replayedId = approvalReader.inFlightBusinessIdByKey(
                ScheduleBusinessTypes.ROOM_BOOKING, applicantUserId, idempotencyKey);
        if (replayedId != null) {
            return assembleOne(replayedId, applicantUserId);
        }
        // 静态时段形状（起止必填、先后、同自然日、未开始）先于锁会议室（#510，ADR 0033）。
        validateWindowShape(request.getStartTime(), request.getEndTime());
        Long generatedId;
        try {
            generatedId = transactions.execute(status -> insertBooking(
                    applicantUserId, request.getEventId(), request.getRoomId(), request.getSubject(),
                    request.getStartTime(), request.getEndTime(), request.getRemark(), idempotencyKey));
        } catch (DuplicateKeyException conflict) {
            // 事务已回滚，必须在事务外重读对手已提交的行（REQUIRES_NEW 保证了这一点）。
            // 唯一键冲突来源：meeting_room_booking（同申请人同键）或 oa_process（需审起审批）；
            // 能找回同键预约即算重放，认不出（跨业务撞键等）按 201 命名拒绝，不漏成全局 500。
            MeetingRoomBooking existing = bookingRepository
                    .findByApplicantAndIdempotencyKey(applicantUserId, idempotencyKey).orElse(null);
            if (existing != null) {
                return assembleOne(existing.getId(), applicantUserId);
            }
            Long conflictId = approvalReader.inFlightBusinessIdByKey(
                    ScheduleBusinessTypes.ROOM_BOOKING, applicantUserId, idempotencyKey);
            if (conflictId == null) {
                throw new BusinessException(201, "提交标识已被使用");
            }
            return assembleOne(conflictId, applicantUserId);
        }
        return assembleOne(generatedId, applicantUserId);
    }

    /**
     * 在<em>当前</em>事务里落一条预约（锁会议室 → 校验/判重 → 插入 →（需审批时）起审批）。
     *
     * <p>#389 的 {@link #submitNew} 把它包在 {@code REQUIRES_NEW} 里；#390 的日程联动
     * （{@link #createForEvent}）直接调用它，让日程与预约落同一个事务——日程回滚时预约一起回滚。
     */
    private Long insertBooking(Long applicantUserId, Long eventId, Long roomId, String subject,
                               LocalDateTime startTime, LocalDateTime endTime, String remark,
                               String idempotencyKey) {
        MeetingRoom room = lockRoomRow(roomId);
        // 锁内再按同键重放复核一次（#510）：两路并发同键时输家拿到会议室行锁后能看到
        // 赢家已提交的预约行，返回同一 id 而不是继续判重撞 201。
        MeetingRoomBooking replay = bookingRepository
                .findByApplicantAndIdempotencyKey(applicantUserId, idempotencyKey).orElse(null);
        if (replay != null) {
            // 跨路径撞键（#505）：该键已落在另一条预约（无关联日程或别的日程）上，不能把旧预约
            // 当成当前日程的重放返回，否则当前日程静默没有自己的预约。
            if (eventId != null && !eventId.equals(replay.getEventId())) {
                throw new BusinessException(201, "提交标识已被使用");
            }
            return replay.getId();
        }
        requireRoomBookable(room);
        // 客户端传来的 eventId 必须是自己组织且未取消的日程（#398 HIGH-1）：否则任意登录用户
        // 可以用他人日程 id 发起预约——劫持对方详情里的 linkedBooking，并在审批中占住时段后
        // 让对方改期/取消自己被 201 挡住（对方无权撤回他人审批单）。
        requireOwnActiveEvent(applicantUserId, eventId);
        validateWindow(room, startTime, endTime);
        requireNoOverlap(room.getId(), startTime, endTime, null);

        MeetingRoomBooking booking = new MeetingRoomBooking();
        booking.setRoomId(room.getId());
        booking.setEventId(eventId);
        booking.setApplicantUserId(applicantUserId);
        booking.setDeptId(requireDept(applicantUserId));
        booking.setSubject(subject.trim());
        booking.setStartTime(startTime);
        booking.setEndTime(endTime);
        booking.setRemark(trimToNull(remark));
        booking.setIdempotencyKey(idempotencyKey);
        booking.setSubmitTime(LocalDateTime.now());
        if (Integer.valueOf(1).equals(room.getNeedApproval())) {
            booking.setStatus(MeetingBookingStatus.SUBMITTED.code());
        } else {
            booking.setStatus(MeetingBookingStatus.ACTIVE.code());
            booking.setFinishTime(LocalDateTime.now());
        }
        bookingRepository.save(booking);
        if (booking.getStatus() == MeetingBookingStatus.SUBMITTED.code()) {
            startApproval(booking, applicantUserId, idempotencyKey);
        }
        return booking.getId();
    }

    // ------------------------------------------------------------------
    // 日程联动（#390，ADR 0080 §5）
    // ------------------------------------------------------------------

    @Override
    public MeetingBookingVo createForEvent(Long applicantUserId, Long eventId, Long roomId,
                                           String subject, LocalDateTime startTime,
                                           LocalDateTime endTime, String idempotencyKey) {
        Long id = insertBooking(applicantUserId, eventId, roomId, subject, startTime, endTime,
                null, requireIdempotencyKey(idempotencyKey));
        return assembleOne(id, applicantUserId);
    }

    @Override
    public void releaseForEvent(Long eventId, Long operatorUserId, String reason) {
        if (eventId == null) {
            return;
        }
        for (MeetingRoomBooking booking : occupyingByEvent(eventId)) {
            MeetingBookingStatus status = MeetingBookingStatus.fromCode(booking.getStatus());
            if (status == MeetingBookingStatus.SUBMITTED) {
                throw new BusinessException(201, "关联预约审批中，请先撤回审批单");
            }
            if (status == MeetingBookingStatus.ACTIVE) {
                requireNotStarted(booking);
                cancel(booking, operatorUserId, reason);
            }
        }
    }

    @Override
    public List<MeetingBookingVo> listByEvent(Long eventId) {
        if (eventId == null) {
            return new ArrayList<>();
        }
        return assemble(bookingRepository.listByEvent(eventId));
    }

    /** 日程名下仍占用的预约行（审批中/已生效），按 id 升序。 */
    private List<MeetingRoomBooking> occupyingByEvent(Long eventId) {
        return bookingRepository.listOccupyingByEvent(eventId);
    }

    /** 重提：同单改时段与主题后重新占坑；拒绝/撤回释放过时段，这里从「审批中/已生效」重走一遍。 */
    private MeetingBookingVo submitExisting(Long applicantUserId, MeetingRoomBooking existing,
                                            MeetingBookingResubmitRequest request,
                                            String idempotencyKey) {
        Long bookingId = existing.getId();
        try {
            transactions.executeWithoutResult(status -> updateForResubmit(
                    applicantUserId, bookingId, request, idempotencyKey));
        } catch (DuplicateKeyException conflict) {
            Long conflictId = approvalReader.inFlightBusinessIdByKey(
                    ScheduleBusinessTypes.ROOM_BOOKING, applicantUserId, idempotencyKey);
            if (conflictId == null) {
                throw new BusinessException(201, "提交标识已被使用");
            }
            return assembleOne(conflictId, applicantUserId);
        }
        return assembleOne(bookingId, applicantUserId);
    }

    /** 重提的事务体：锁会议室 → 校验 → CAS 改行 →（需审批时）起审批。 */
    private void updateForResubmit(Long applicantUserId, Long bookingId,
                                   MeetingBookingResubmitRequest request, String idempotencyKey) {
        MeetingRoom room = lockRoom(request.getRoomId());
        requireOwnActiveEvent(applicantUserId, request.getEventId());
        validateWindow(room, request.getStartTime(), request.getEndTime());
        // 排除自身：被拒/撤回的行已不在占用集合里，但重提可能沿用同一时段。
        requireNoOverlap(room.getId(), request.getStartTime(), request.getEndTime(), bookingId);

        boolean needApproval = Integer.valueOf(1).equals(room.getNeedApproval());
        int newStatus = needApproval
                ? MeetingBookingStatus.SUBMITTED.code()
                : MeetingBookingStatus.ACTIVE.code();
        MeetingRoomBooking update = new MeetingRoomBooking();
        update.setId(bookingId);
        update.setApplicantUserId(applicantUserId);
        update.setRoomId(room.getId());
        update.setEventId(request.getEventId());
        update.setDeptId(requireDept(applicantUserId));
        update.setSubject(request.getSubject().trim());
        update.setStartTime(request.getStartTime());
        update.setEndTime(request.getEndTime());
        update.setRemark(trimToNull(request.getRemark()));
        update.setStatus(newStatus);
        update.setSubmitTime(LocalDateTime.now());
        update.setFinishTime(needApproval ? null : LocalDateTime.now());
        if (!bookingRepository.updateForResubmit(update)) {
            throw new BusinessException(201, "预约状态已变化，请刷新后重试");
        }
        if (needApproval) {
            MeetingRoomBooking reloaded = bookingRepository.getById(bookingId);
            startApproval(reloaded, applicantUserId, idempotencyKey);
        }
    }

    // ------------------------------------------------------------------
    // 后台台账
    // ------------------------------------------------------------------

    @Override
    public IPage<MeetingBookingVo> ledger(Page<MeetingBookingVo> page, MeetingBookingQueryVo query,
                                          DataScope scope) {
        IPage<MeetingBookingVo> result = bookingRepository.pageLedger(page, query, scope);
        for (MeetingBookingVo row : result.getRecords()) {
            decorate(row);
        }
        return result;
    }

    @Override
    public MeetingBookingVo ledgerDetail(Long id, DataScope scope) {
        MeetingBookingVo vo = bookingRepository.findLedgerDetail(id, scope);
        if (vo == null) {
            throw new BusinessException(201, "预约不存在");
        }
        decorate(vo);
        vo.setLatestApproval(approvalReader.latestSummary(
                ScheduleBusinessTypes.ROOM_BOOKING, vo.getId()));
        return vo;
    }

    @Override
    @Transactional
    public MeetingBookingVo forceCancel(Long id, Long operatorUserId, DataScope scope, String reason) {
        MeetingBookingVo row = ledgerDetail(id, scope);
        // 强制取消只作用于未开始的已生效预约；审批中一律拒绝（ADR 0066/0067：单据不反写审批）。
        MeetingBookingStatus status = MeetingBookingStatus.fromCode(row.getStatus());
        if (status == MeetingBookingStatus.SUBMITTED) {
            throw new BusinessException(201, "审批中的预约请由申请人撤回或审批人拒绝");
        }
        if (status != MeetingBookingStatus.ACTIVE) {
            throw new BusinessException(201, "只有已生效的预约可以强制取消");
        }
        // 「未开始」= startTime 还没到。只看 finished（endTime 已过）会把**进行中**的会议也放进来，
        // 而 ADR 0080 §4 只允许取消还没开始的预约。
        if (row.getStartTime() != null && !row.getStartTime().isAfter(LocalDateTime.now())) {
            throw new BusinessException(201, "已开始或已结束的预约不能强制取消");
        }
        MeetingRoomBooking booking = bookingRepository.getById(id);
        if (booking == null) {
            throw new BusinessException(201, "预约不存在");
        }
        cancel(booking, operatorUserId, StringUtils.hasText(reason) ? reason.trim() : "管理员强制取消");
        return ledgerDetail(id, scope);
    }

    /** 台账行的派生字段：finished 与脱敏主题。 */
    private void decorate(MeetingBookingVo vo) {
        vo.setFinished(isFinished(vo.getStatus(), vo.getEndTime()));
        vo.setDisplaySubject(vo.getSubject());
    }

    private static boolean isFinished(Integer status, LocalDateTime endTime) {
        return Integer.valueOf(MeetingBookingStatus.ACTIVE.code()).equals(status)
                && endTime != null && !endTime.isAfter(LocalDateTime.now());
    }

    // ------------------------------------------------------------------
    // 校验与写
    // ------------------------------------------------------------------

    /** 锁会议室行（事务内）；停用会议室禁止新预约与重提。 */
    @Override
    public MeetingRoom lockRoom(Long roomId) {
        MeetingRoom room = lockRoomRow(roomId);
        requireRoomBookable(room);
        return room;
    }

    /**
     * 只锁会议室行、不校验启用态（#398）：日程只改标题/受邀人时原会议室可能已被停用，
     * 那种改法不该报「会议室已停用」。
     */
    @Override
    public MeetingRoom lockRoomRow(Long roomId) {
        if (roomId == null) {
            throw new BusinessException(201, "会议室不能为空");
        }
        MeetingRoom room = roomRepository.findForUpdate(roomId).orElse(null);
        if (room == null) {
            throw new BusinessException(201, "会议室不存在");
        }
        return room;
    }

    @Override
    public void requireRoomBookable(MeetingRoom room) {
        if (room == null || !Integer.valueOf(ROOM_ENABLED).equals(room.getStatus())) {
            throw new BusinessException(201, "会议室已停用，不能预约");
        }
    }

    /** 静态时段形状：必填、正时长、同自然日、未开始（不依赖会议室，可先于行锁校验）。 */
    private static void validateWindowShape(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) {
            throw new BusinessException(201, "预约起止时间不能为空");
        }
        if (!end.isAfter(start)) {
            throw new BusinessException(201, "结束时间必须晚于开始时间");
        }
        if (!start.toLocalDate().equals(end.minusNanos(1).toLocalDate())
                && !start.toLocalDate().equals(end.toLocalDate())) {
            throw new BusinessException(201, "单次预约必须在同一自然日内");
        }
        if (start.isBefore(LocalDateTime.now())) {
            throw new BusinessException(201, "开始时间不能早于当前时间");
        }
    }

    @Override
    public Optional<MeetingRoomBooking> findReplayBooking(
            Long applicantUserId, String idempotencyKey) {
        if (applicantUserId == null || !StringUtils.hasText(idempotencyKey)) {
            return Optional.empty();
        }
        return bookingRepository.findByApplicantAndIdempotencyKey(
                applicantUserId, idempotencyKey.trim());
    }

    /** 时段校验：静态形状 + 落在会议室开放时段内。 */
    private static void validateWindow(MeetingRoom room, LocalDateTime start, LocalDateTime end) {
        validateWindowShape(start, end);
        if (room.getOpenStart() != null && room.getOpenEnd() != null) {
            LocalDateTime openStart = start.toLocalDate().atTime(room.getOpenStart());
            LocalDateTime openEnd = start.toLocalDate().atTime(room.getOpenEnd());
            if (start.isBefore(openStart) || end.isAfter(openEnd)) {
                throw new BusinessException(201, "预约时段必须落在会议室开放时段内");
            }
        }
    }

    /** 半开区间判重：调用方已持会议室行锁。 */
    private void requireNoOverlap(Long roomId, LocalDateTime start, LocalDateTime end, Long excludeId) {
        if (bookingRepository.countOverlapping(roomId, start, end, excludeId) > 0) {
            throw new BusinessException(201, "该时段已被占用");
        }
    }

    /**
     * 关联日程只能是本人组织且未取消的日程（#398 HIGH-1）；{@code eventId} 为空时不校验。
     *
     * <p>两个拒绝分支共用一句文案（#398 安全复审）：分开给「不存在或已取消」与「只能关联本人」
     * 会让任意登录用户拿同一个 {@code eventId} 探出他人私有日程是否存在。
     *
     * <p>用锁定读而非普通读：与 {@code ScheduleEventServiceImpl.cancel}（锁 event 行后再释放
     * 预约）共用同一行锁，避免「校验通过 → 日程随即被取消 → 预约仍挂上去」的窗口。
     * 调用方此前已锁会议室行，{@code room → event} 的顺序与日程侧一致。
     */
    private void requireOwnActiveEvent(Long applicantUserId, Long eventId) {
        if (eventId == null) {
            return;
        }
        ScheduleEvent event = eventRepository.findForUpdate(eventId).orElse(null);
        if (event == null
                || !Integer.valueOf(ScheduleVisibility.EVENT_ACTIVE).equals(event.getStatus())
                || !applicantUserId.equals(event.getOrganizerUserId())) {
            throw new BusinessException(201, "关联日程不存在或不可关联");
        }
    }

    private void startApproval(MeetingRoomBooking booking, Long applicantUserId, String idempotencyKey) {
        SysUser applicant = userRepository.getById(applicantUserId);
        if (applicant == null) {
            throw new BusinessException(201, "预约人不存在");
        }
        if (!StringUtils.hasText(applicant.getName())) {
            applicant.setName(applicant.getUsername());
        }
        BusinessApprovalStart command = new BusinessApprovalStart(
                applicant,
                ScheduleBusinessTypes.ROOM_BOOKING,
                booking.getId(),
                idempotencyKey,
                summaryText(booking, applicant),
                List.of());
        approvalStarter.start(command);
    }

    private static String summaryText(MeetingRoomBooking booking, SysUser applicant) {
        StringBuilder builder = new StringBuilder();
        builder.append("预约单号：").append(booking.getId()).append('\n');
        builder.append("预约人：").append(applicant.getName()).append('\n');
        builder.append("主题：").append(booking.getSubject()).append('\n');
        builder.append("开始：").append(booking.getStartTime()).append('\n');
        builder.append("结束：").append(booking.getEndTime()).append('\n');
        if (StringUtils.hasText(booking.getRemark())) {
            builder.append("备注：").append(booking.getRemark()).append('\n');
        }
        return builder.toString().trim();
    }

    private MeetingRoomBooking requireOwn(Long applicantUserId, Long id) {
        if (id == null) {
            throw new BusinessException(201, "预约不存在");
        }
        MeetingRoomBooking booking = bookingRepository.getById(id);
        if (booking == null || !applicantUserId.equals(booking.getApplicantUserId())) {
            throw new BusinessException(201, "预约不存在");
        }
        return booking;
    }

    private static void requireNotStarted(MeetingRoomBooking booking) {
        if (booking.getStartTime() != null && !booking.getStartTime().isAfter(LocalDateTime.now())) {
            throw new BusinessException(201, "已开始的预约不能取消");
        }
    }

    private void cancel(MeetingRoomBooking booking, Long operatorUserId, String reason) {
        boolean updated = bookingRepository.cancelActive(
                booking.getId(), operatorUserId, reason, LocalDateTime.now());
        if (!updated) {
            throw new BusinessException(201, "预约状态已变化，请刷新后重试");
        }
    }

    private Long requireDept(Long applicantUserId) {
        Long deptId = userRepository.findDeptId(applicantUserId).orElse(null);
        if (deptId == null) {
            throw new BusinessException(201, "预约人没有所属部门，不能预约会议室");
        }
        return deptId;
    }

    private static String requireIdempotencyKey(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(201, "提交标识不能为空");
        }
        return raw.trim();
    }

    // ------------------------------------------------------------------
    // 读装配与脱敏
    // ------------------------------------------------------------------

    private MeetingBookingVo assembleOne(Long id, Long viewerUserId) {
        MeetingRoomBooking booking = bookingRepository.getById(id);
        if (booking == null) {
            throw new BusinessException(201, "预约不存在");
        }
        return assemble(List.of(booking)).get(0);
    }

    private List<MeetingBookingVo> assemble(List<MeetingRoomBooking> rows) {
        if (rows.isEmpty()) {
            return new ArrayList<>();
        }
        Set<Long> userIds = new LinkedHashSet<>();
        Set<Long> roomIds = new LinkedHashSet<>();
        Set<Long> deptIds = new LinkedHashSet<>();
        for (MeetingRoomBooking row : rows) {
            userIds.add(row.getApplicantUserId());
            roomIds.add(row.getRoomId());
            if (row.getDeptId() != null) {
                deptIds.add(row.getDeptId());
            }
        }
        Map<Long, ScheduleUserRefVo> users = new HashMap<>();
        for (ScheduleUserRefVo ref : userRepository.listUserRefs(userIds)) {
            users.put(ref.getId(), ref);
        }
        Map<Long, MeetingRoom> rooms = new HashMap<>();
        for (MeetingRoom room : roomRepository.listByIds(roomIds)) {
            rooms.put(room.getId(), room);
        }
        Map<Long, String> deptNames = deptNames(deptIds);

        List<MeetingBookingVo> result = new ArrayList<>(rows.size());
        for (MeetingRoomBooking row : rows) {
            MeetingBookingVo vo = new MeetingBookingVo();
            vo.setId(row.getId());
            vo.setRoomId(row.getRoomId());
            MeetingRoom room = rooms.get(row.getRoomId());
            vo.setRoomName(room == null ? null : room.getName());
            vo.setEventId(row.getEventId());
            vo.setApplicantUserId(row.getApplicantUserId());
            ScheduleUserRefVo user = users.get(row.getApplicantUserId());
            vo.setApplicantName(user == null ? null : user.getDisplayName());
            vo.setDeptId(row.getDeptId());
            vo.setDeptName(deptNames.get(row.getDeptId()));
            vo.setSubject(row.getSubject());
            vo.setDisplaySubject(row.getSubject());
            vo.setStartTime(row.getStartTime());
            vo.setEndTime(row.getEndTime());
            vo.setStatus(row.getStatus());
            vo.setFinished(isFinished(row.getStatus(), row.getEndTime()));
            vo.setRemark(row.getRemark());
            vo.setCancelReason(row.getCancelReason());
            vo.setCanceledBy(row.getCanceledBy());
            vo.setSubmitTime(row.getSubmitTime());
            vo.setFinishTime(row.getFinishTime());
            result.add(vo);
        }
        return result;
    }

    /**
     * 时间轴主题脱敏（ADR 0080 §6）：本人预约、或关联日程的组织者/已接受受邀人、
     * 或关联日程全员公开时给真实主题；其余显示「已占用」。
     */
    private String subjectForViewer(MeetingBookingSlotVo slot, Long viewerUserId, boolean mine) {
        if (mine) {
            return slot.getSubject();
        }
        if (viewerUserId == null) {
            return "已占用";
        }
        Integer visibility = slot.getEventVisibility();
        if (visibility == null) {
            return "已占用";
        }
        if (Integer.valueOf(ScheduleVisibility.PUBLIC).equals(visibility)) {
            return slot.getSubject();
        }
        if (viewerUserId.equals(slot.getEventOrganizerUserId())) {
            return slot.getSubject();
        }
        return Integer.valueOf(1).equals(slot.getEventAccepted()) ? slot.getSubject() : "已占用";
    }

    private Map<Long, String> deptNames(Set<Long> deptIds) {
        if (deptIds.isEmpty()) {
            return new HashMap<>();
        }
        // 台账/详情共用：部门名只读存活行（ADR 0050）。
        return bookingRepository.findDeptNames(deptIds);
    }

    /** 极端日期溢出翻成命名 201（#510，低 229e：时间轴日期参数不再漏成 500）。 */
    private static LocalDate plusDaysGuarded(LocalDate date, long days) {
        try {
            return date.plusDays(days);
        } catch (DateTimeException overflow) {
            throw new BusinessException(201, "日期超出支持范围");
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
