package com.lautung.lingshu.oa.expense.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseLedgerRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseUserRepository;
import com.lautung.lingshu.oa.expense.service.ExpenseClaimService;
import com.lautung.lingshu.oa.expense.service.ExpenseLedgerService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimStatus;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseLedgerQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseLedgerVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatRowVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatSummaryVo;
import com.lautung.lingshu.oa.vo.system.DictDataVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 报销台账与统计实现（#386，ADR 0072）：五档范围落单头 dept_id + applicant_id，范围外与不存在
 * 同文案「报销单不存在」，不能靠 ID 绕过；付款登记只作用于已通过单据，不改审批状态机。
 */
@Service
public class ExpenseLedgerServiceImpl implements ExpenseLedgerService {

    private static final String EXPENSE_TYPE_DICT = "expense_type";

    private final ExpenseLedgerRepository ledgerRepository;

    private final ExpenseClaimRepository claimRepository;

    private final ExpenseUserRepository userRepository;

    private final ExpenseClaimService claimService;

    private final SysDictService dictService;

    public ExpenseLedgerServiceImpl(ExpenseLedgerRepository ledgerRepository,
                                    ExpenseClaimRepository claimRepository,
                                    ExpenseUserRepository userRepository,
                                    ExpenseClaimService claimService,
                                    SysDictService dictService) {
        this.ledgerRepository = ledgerRepository;
        this.claimRepository = claimRepository;
        this.userRepository = userRepository;
        this.claimService = claimService;
        this.dictService = dictService;
    }

    @Override
    public IPage<ExpenseLedgerVo> page(Page<ExpenseLedgerVo> page, ExpenseLedgerQueryVo query,
                                       DataScope scope) {
        requireStatusFilter(query);
        return ledgerRepository.pageLedger(page, query, scope);
    }

    @Override
    public ExpenseClaimVo detail(Long id, DataScope scope) {
        ExpenseClaim claim = requireScoped(id, scope);
        // 后台详情与台账同口径：只读已提交过的单据，草稿只在本人办事面（ADR 0072）。
        if (ExpenseClaimStatus.fromCode(claim.getStatus()) == ExpenseClaimStatus.DRAFT) {
            throw new BusinessException(201, "报销单不存在");
        }
        // 后台详情复用个人详情的装配（明细/发票/审批摘要）；归属已由范围校验覆盖。
        return claimService.detail(claim.getApplicantId(), claim.getId());
    }

    @Override
    @Transactional
    public ExpenseClaimVo pay(Long id, Long operatorUserId, DataScope scope) {
        // 事务内首条 DB 查询即单头行锁（#502，CODING_STANDARDS「获锁前无非锁读」）：
        // 先普通 getById 会在 InnoDB REPEATABLE READ 提前定格读视图，CAS 0 行后的重读及
        // 返回详情都会看到并发对手提交前的旧 payStatus。
        ExpenseClaim claim = requireScopedForUpdate(id, scope);
        if (!Integer.valueOf(ExpenseClaimStatus.APPROVED.code()).equals(claim.getStatus())) {
            throw new BusinessException(201, "只有已通过的报销单可以登记付款");
        }
        Date now = new Date();
        // 条件更新收敛并发：只有「已通过且未付」才翻转；已付重复登记按幂等 no-op。
        int updated = claimRepository.markPaid(id, operatorUserId, now);
        if (updated == 0) {
            // 未更新只允许一种解释：并发对手已把它登记为已付（幂等 no-op）。
            // 其他任何情况（状态被改掉、行被删）都必须报出来，不能静默返回「成功」。
            // 锁定当前读重判，避免旧读视图把对手刚提交的已付看成未付。
            ExpenseClaim current = claimRepository.lockByIdForUpdate(id).orElse(null);
            if (current == null
                    || !Integer.valueOf(ExpenseClaimStatus.APPROVED.code()).equals(current.getStatus())
                    || !Integer.valueOf(1).equals(current.getPayStatus())) {
                throw new BusinessException(201, "单据状态已变化，请刷新后重试");
            }
        }
        return detailAfterWrite(claim, id);
    }

    @Override
    @Transactional
    public ExpenseClaimVo unpay(Long id, DataScope scope) {
        ExpenseClaim claim = requireScopedForUpdate(id, scope);
        // 撤销付款与付款登记同前置（#398）：登记只作用于已通过单据，撤销也必须要求 status = 2，
        // 否则「已通过 → 撤销付款」与「审批侧回滚 → 撤销付款」的并发组合能撤销出一笔从未付过的账。
        if (!Integer.valueOf(ExpenseClaimStatus.APPROVED.code()).equals(claim.getStatus())) {
            throw new BusinessException(201, "只有已通过的报销单可以撤销付款");
        }
        if (!Integer.valueOf(1).equals(claim.getPayStatus())) {
            throw new BusinessException(201, "只有已付款的报销单可以撤销付款");
        }
        int updated = claimRepository.clearPaid(id);
        if (updated == 0) {
            ExpenseClaim current = claimRepository.lockByIdForUpdate(id).orElse(null);
            if (current == null
                    || !Integer.valueOf(ExpenseClaimStatus.APPROVED.code()).equals(current.getStatus())
                    || !Integer.valueOf(0).equals(current.getPayStatus())) {
                throw new BusinessException(201, "单据状态已变化，请刷新后重试");
            }
        }
        return detailAfterWrite(claim, id);
    }

    @Override
    public List<SysDept> enabledDepts() {
        return userRepository.listEnabledDepts();
    }

    @Override
    public ExpenseStatSummaryVo summary(ExpenseStatQueryVo query, DataScope scope) {
        LocalDate now = LocalDate.now();
        Date yearStart = atStartOfDay(now.withDayOfYear(1));
        Date monthStart = atStartOfDay(now.withDayOfMonth(1));
        ExpenseStatSummaryVo summary = ledgerRepository.statSummary(query, scope, yearStart, monthStart);
        return summary == null ? new ExpenseStatSummaryVo() : normalize(summary);
    }

    @Override
    public List<ExpenseStatRowVo> monthlyByType(ExpenseStatQueryVo query, DataScope scope) {
        List<ExpenseStatRowVo> rows = ledgerRepository.monthlyByType(query, scope);
        Map<String, String> labels = typeLabels();
        for (ExpenseStatRowVo row : rows) {
            row.setExpenseTypeLabel(labels.getOrDefault(row.getExpenseType(), row.getExpenseType()));
        }
        return rows;
    }

    /** 五档范围读回：不存在或范围外一律「报销单不存在」。 */
    private ExpenseClaim requireScoped(Long id, DataScope scope) {
        if (id == null || scope == null) {
            throw new BusinessException(201, "报销单不存在");
        }
        return requireInScope(claimRepository.getById(id), scope);
    }

    /**
     * 五档范围锁定读回（#502）：付款登记/撤销的事务内首条 DB 查询必须是单头行锁，
     * 避免先普通读定格 InnoDB REPEATABLE READ 读视图。
     */
    private ExpenseClaim requireScopedForUpdate(Long id, DataScope scope) {
        if (id == null || scope == null) {
            throw new BusinessException(201, "报销单不存在");
        }
        return requireInScope(claimRepository.lockByIdForUpdate(id).orElse(null), scope);
    }

    private static ExpenseClaim requireInScope(ExpenseClaim claim, DataScope scope) {
        if (claim == null || !inScope(claim, scope)) {
            throw new BusinessException(201, "报销单不存在");
        }
        return claim;
    }

    /**
     * 写后详情：首条 DB 查询已是锁定读，detail 的普通读在此刻才建立读视图，
     * 不会从旧快照取回旧 payStatus（#502）。
     */
    private ExpenseClaimVo detailAfterWrite(ExpenseClaim claim, Long id) {
        return claimService.detail(claim.getApplicantId(), id);
    }

    private static boolean inScope(ExpenseClaim claim, DataScope scope) {
        if (scope.isUnrestricted()) {
            return true;
        }
        Set<Long> deptIds = scope.getDeptIds();
        if (claim.getDeptId() != null && deptIds != null && deptIds.contains(claim.getDeptId())) {
            return true;
        }
        return scope.getSelfUserId() != null
                && scope.getSelfUserId().equals(claim.getApplicantId());
    }

    private static void requireStatusFilter(ExpenseLedgerQueryVo query) {
        if (query != null && query.getStatus() != null) {
            ExpenseClaimStatus status = ExpenseClaimStatus.fromCode(query.getStatus());
            if (status == null || status == ExpenseClaimStatus.DRAFT) {
                throw new BusinessException(201, "台账不展示草稿，状态筛选不合法");
            }
        }
    }

    private Map<String, String> typeLabels() {
        List<DictDataVo> dict = dictService.findEnabledData(EXPENSE_TYPE_DICT);
        Map<String, String> labels = new HashMap<>();
        if (dict != null) {
            for (DictDataVo data : dict) {
                labels.put(data.dictValue(), data.dictLabel());
            }
        }
        return labels;
    }

    private static Date atStartOfDay(LocalDate date) {
        LocalDateTime start = date.atStartOfDay();
        return Date.from(start.atZone(ZoneId.systemDefault()).toInstant());
    }

    private static ExpenseStatSummaryVo normalize(ExpenseStatSummaryVo summary) {
        if (summary.getMonthApprovedAmount() == null) {
            summary.setMonthApprovedAmount(BigDecimal.ZERO);
        }
        if (summary.getYearApprovedAmount() == null) {
            summary.setYearApprovedAmount(BigDecimal.ZERO);
        }
        if (summary.getUnpaidApprovedAmount() == null) {
            summary.setUnpaidApprovedAmount(BigDecimal.ZERO);
        }
        return summary;
    }
}
