package com.lautung.lingshu.oa.attendance.application;

import com.lautung.lingshu.oa.attendance.calendar.AttendanceCalendar;
import com.lautung.lingshu.oa.attendance.calendar.AttendanceCalendarView;
import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveLedgerRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveTypeRepository;
import com.lautung.lingshu.oa.attendance.service.AttendanceLedgerService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceApplyStatus;
import com.lautung.lingshu.oa.model.attendance.AttendanceBusinessTypes;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeave;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveLedger;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveType;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveBalanceVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveVo;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Date;

/**
 * 请假单适配器（#294，ADR 0075；#450 四层波，ADR 0086）：生命周期 module 的请假领域
 * 差异唯一落点。
 *
 * <p>提交前校验（类型/事由/日历定稿/区间重叠/余额）、提交快照（天数与小时数）、
 * 审批摘要文案、终态扣减流水（entry_type=2、恒负）与 VO 投影都在这里；草稿 CAS、
 * 提交序列、同键重放与终态仲裁在 {@link DocumentLifecycle}。持久化经 Repository。
 */
@Component
public class AttendanceLeaveDocumentAdapter
        implements ApplyDocumentAdapter<AttendanceLeave, AttendanceLeaveDocumentAdapter.FinalizedSpan,
        AttendanceLeaveVo> {

    /** 请假日期区间上限（含首尾，中 42d）：避免逐日循环与日历推导被超长区间拖垮。 */
    public static final long MAX_LEAVE_SPAN_DAYS = 365;

    private final AttendanceLeaveRepository leaveRepository;

    private final AttendanceLeaveTypeRepository leaveTypeRepository;

    private final AttendanceLeaveLedgerRepository ledgerRepository;

    private final AttendanceLedgerService ledgerService;

    private final AttendanceCalendar calendar;

    public AttendanceLeaveDocumentAdapter(AttendanceLeaveRepository leaveRepository,
                                          AttendanceLeaveTypeRepository leaveTypeRepository,
                                          AttendanceLeaveLedgerRepository ledgerRepository,
                                          AttendanceLedgerService ledgerService,
                                          AttendanceCalendar calendar) {
        this.leaveRepository = leaveRepository;
        this.leaveTypeRepository = leaveTypeRepository;
        this.ledgerRepository = ledgerRepository;
        this.ledgerService = ledgerService;
        this.calendar = calendar;
    }

    @Override
    public String businessType() {
        return AttendanceBusinessTypes.LEAVE;
    }

    @Override
    public String label() {
        return "请假单";
    }

    @Override
    public DocumentSnapshot<AttendanceLeave> load(Long id) {
        AttendanceLeave leave = id == null ? null : leaveRepository.getById(id);
        return toSnapshot(leave);
    }

    @Override
    public DocumentSnapshot<AttendanceLeave> loadForUpdate(Long id) {
        AttendanceLeave leave = leaveRepository.lockByIdForUpdate(id).orElse(null);
        return toSnapshot(leave);
    }

    private static DocumentSnapshot<AttendanceLeave> toSnapshot(AttendanceLeave leave) {
        if (leave == null) {
            return null;
        }
        return new DocumentSnapshot<>(leave, leave.getId(), leave.getApplicantId(),
                AttendanceApplyStatus.fromCode(leave.getStatus()),
                leave.getContentVersion() == null ? 0 : leave.getContentVersion());
    }

    @Override
    public Long insertDraft(AttendanceLeave draft) {
        leaveRepository.save(draft);
        return draft.getId();
    }

    @Override
    public int casUpdateDraft(Long applicantId, Long id, AttendanceLeave draft) {
        return leaveRepository.updateDraft(applicantId, id, draft);
    }

    @Override
    public int casDeleteDraft(Long applicantId, Long id) {
        return leaveRepository.deleteDraft(applicantId, id);
    }

    /**
     * 提交前定稿：类型 → 事由 → 日历定稿天数小时（未入组/无班次/区间无工作日 201）→
     * 区间重叠 → 余额（含在途）。
     */
    @Override
    public SubmitPlan<FinalizedSpan> prepareSubmit(DocumentSnapshot<AttendanceLeave> document) {
        AttendanceLeave leave = document.document();
        AttendanceLeaveType type = requireEnabledType(leave.getLeaveTypeId());
        if (ApplyTexts.trimToNull(leave.getReason()) == null) {
            throw new BusinessException(201, "请假事由不能为空");
        }
        FinalizedSpan span = finalizeDaysAndHours(
                document.applicantId(), leave.getStartDate(), leave.getEndDate());
        requireNoOverlap(document.applicantId(), document.id(), leave.getStartDate(), leave.getEndDate());
        if (Integer.valueOf(1).equals(type.getBalanceRequired())) {
            requireBalance(document.applicantId(), type, span.hours());
        }
        return new SubmitPlan<>(span, leaveSummary(type, leave, span));
    }

    @Override
    public int casMarkSubmitted(Long applicantId, Long id, Integer expectedContentVersion,
                                FinalizedSpan span, Date submitTime) {
        return leaveRepository.casMarkSubmitted(
                applicantId, id, expectedContentVersion, span.days(), span.hours(), submitTime);
    }

    @Override
    public int casMarkTerminal(Long id, AttendanceApplyStatus target, Date finishTime) {
        return leaveRepository.casMarkTerminal(id, target, finishTime);
    }

    /** 通过扣减：一行入口类型 2、恒负的流水，业务键指回请假单。 */
    @Override
    public void settleApproved(Long id) {
        AttendanceLeave leave = leaveRepository.getById(id);
        if (leave == null) {
            throw new BusinessException(201, "请假单不存在");
        }
        if (leave.getHours() == null) {
            throw new BusinessException(201, "请假单小时数缺失，不能写扣减流水");
        }
        AttendanceLeaveLedger ledger = new AttendanceLeaveLedger();
        ledger.setUserId(leave.getApplicantId());
        ledger.setLeaveTypeId(leave.getLeaveTypeId());
        ledger.setEntryType(AttendanceLeaveLedger.ENTRY_DEDUCT);
        ledger.setChangeHours(leave.getHours().abs().negate());
        ledger.setBusinessType(AttendanceBusinessTypes.LEAVE);
        ledger.setBusinessId(leave.getId());
        ledger.setRemark("请假审批通过扣减");
        ledgerRepository.save(ledger);
    }

    @Override
    public AttendanceLeaveVo detail(Long applicantId, Long id) {
        AttendanceLeaveVo vo = leaveRepository.findMyLeaveDetail(id, applicantId);
        if (vo == null) {
            throw new BusinessException(201, "请假单不存在");
        }
        return vo;
    }

    @Override
    public void bindApproval(AttendanceLeaveVo projection, BusinessApprovalSummary summary) {
        projection.setApproval(summary);
    }

    /**
     * 提交时定稿的天数与小时数：打开考勤日历视图取区间事实（休假日剔除、补班日照算），
     * 未入组/无班次/区间无工作日按现有 201 命名拒绝——日历只给可判定的空形状，
     * 拒绝时机与文案留在请假 adapter（#293，ADR 0074）。
     */
    private FinalizedSpan finalizeDaysAndHours(Long applicantId, LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null) {
            throw new BusinessException(201, "请假日期不能为空");
        }
        requireValidDateRange(startDate, endDate);
        AttendanceCalendarView view = calendar.open(applicantId, startDate, endDate);
        if (!view.hasMember()) {
            throw new BusinessException(201, "未加入考勤组，不能提交请假");
        }
        if (view.shift() == null) {
            throw new BusinessException(201, "考勤组未绑定有效班次");
        }
        int days = view.workdayCount();
        if (days == 0) {
            throw new BusinessException(201, "请假区间没有工作日");
        }
        BigDecimal hours = view.dailyHours().multiply(BigDecimal.valueOf(days))
                .setScale(2, RoundingMode.HALF_UP);
        return new FinalizedSpan(days, hours);
    }

    /** 提交时定稿的天数与小时数。 */
    public record FinalizedSpan(int days, BigDecimal hours) {
    }

    private AttendanceLeaveType requireEnabledType(Long leaveTypeId) {
        AttendanceLeaveType type = leaveTypeId == null ? null : leaveTypeRepository.getById(leaveTypeId);
        if (type == null) {
            throw new BusinessException(201, "假期类型不存在");
        }
        if (!Integer.valueOf(AttendanceLeaveType.STATUS_ENABLED).equals(type.getStatus())) {
            throw new BusinessException(201, "假期类型已停用");
        }
        return type;
    }

    /** 草稿保存/修改与提交共用的日期区间校验：先有序，再限跨度（含首尾）。 */
    public static void requireValidDateRange(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null) {
            return;
        }
        if (startDate.isAfter(endDate)) {
            throw new BusinessException(201, "开始日期不能晚于结束日期");
        }
        long spanDays = ChronoUnit.DAYS.between(startDate, endDate) + 1;
        if (spanDays > MAX_LEAVE_SPAN_DAYS) {
            throw new BusinessException(201,
                    "请假日期跨度不能超过 " + MAX_LEAVE_SPAN_DAYS + " 天");
        }
    }

    private void requireNoOverlap(Long applicantId, Long id, LocalDate startDate, LocalDate endDate) {
        if (leaveRepository.countOverlapping(applicantId, id, startDate, endDate) > 0) {
            throw new BusinessException(201, "与本人已通过或在途的请假日期重叠");
        }
    }

    private void requireBalance(Long applicantId, AttendanceLeaveType type, BigDecimal hours) {
        BigDecimal available = BigDecimal.ZERO;
        for (AttendanceLeaveBalanceVo balance : ledgerService.balances(applicantId)) {
            if (type.getId().equals(balance.getLeaveTypeId())) {
                available = balance.getAvailableHours() == null
                        ? BigDecimal.ZERO : balance.getAvailableHours();
                break;
            }
        }
        if (available.compareTo(hours) < 0) {
            throw new BusinessException(201, "可用余额不足");
        }
    }

    private static String leaveSummary(AttendanceLeaveType type, AttendanceLeave leave,
                                       FinalizedSpan span) {
        return type.getName() + " " + span.days() + " 天（" + span.hours().toPlainString()
                + " 小时），" + leave.getStartDate() + " 至 " + leave.getEndDate();
    }
}
