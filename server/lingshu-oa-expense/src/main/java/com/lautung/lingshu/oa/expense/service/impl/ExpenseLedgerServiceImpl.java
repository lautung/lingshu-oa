package com.lautung.lingshu.oa.expense.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.expense.mapper.ExpenseClaimMapper;
import com.lautung.lingshu.oa.expense.mapper.ExpenseLedgerMapper;
import com.lautung.lingshu.oa.expense.mapper.ExpenseUserMapper;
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

    private final ExpenseLedgerMapper ledgerMapper;

    private final ExpenseClaimMapper claimMapper;

    private final ExpenseUserMapper userMapper;

    private final ExpenseClaimService claimService;

    private final SysDictService dictService;

    public ExpenseLedgerServiceImpl(ExpenseLedgerMapper ledgerMapper,
                                    ExpenseClaimMapper claimMapper,
                                    ExpenseUserMapper userMapper,
                                    ExpenseClaimService claimService,
                                    SysDictService dictService) {
        this.ledgerMapper = ledgerMapper;
        this.claimMapper = claimMapper;
        this.userMapper = userMapper;
        this.claimService = claimService;
        this.dictService = dictService;
    }

    @Override
    public IPage<ExpenseLedgerVo> page(Page<ExpenseLedgerVo> page, ExpenseLedgerQueryVo query,
                                       DataScope scope) {
        requireStatusFilter(query);
        return ledgerMapper.selectLedgerPage(page, query, scope);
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
        ExpenseClaim claim = requireScoped(id, scope);
        if (!Integer.valueOf(ExpenseClaimStatus.APPROVED.code()).equals(claim.getStatus())) {
            throw new BusinessException(201, "只有已通过的报销单可以登记付款");
        }
        Date now = new Date();
        // 条件更新收敛并发：只有「已通过且未付」才翻转；已付重复登记按幂等 no-op。
        int updated = claimMapper.update(null, new LambdaUpdateWrapper<ExpenseClaim>()
                .eq(ExpenseClaim::getId, id)
                .eq(ExpenseClaim::getStatus, ExpenseClaimStatus.APPROVED.code())
                .eq(ExpenseClaim::getPayStatus, 0)
                .set(ExpenseClaim::getPayStatus, 1)
                .set(ExpenseClaim::getPaidTime, now)
                .set(ExpenseClaim::getPaidBy, operatorUserId));
        if (updated == 0) {
            // 未更新只允许一种解释：并发对手已把它登记为已付（幂等 no-op）。
            // 其他任何情况（状态被改掉、行被删）都必须报出来，不能静默返回「成功」。
            ExpenseClaim current = claimMapper.selectById(id);
            if (current == null || !Integer.valueOf(1).equals(current.getPayStatus())) {
                throw new BusinessException(201, "单据状态已变化，请刷新后重试");
            }
        }
        return claimService.detail(claim.getApplicantId(), id);
    }

    @Override
    @Transactional
    public ExpenseClaimVo unpay(Long id, DataScope scope) {
        ExpenseClaim claim = requireScoped(id, scope);
        // 撤销付款与付款登记同前置（#398）：登记只作用于已通过单据，撤销也必须要求 status = 2，
        // 否则「已通过 → 撤销付款」与「审批侧回滚 → 撤销付款」的并发组合能撤销出一笔从未付过的账。
        if (!Integer.valueOf(ExpenseClaimStatus.APPROVED.code()).equals(claim.getStatus())) {
            throw new BusinessException(201, "只有已通过的报销单可以撤销付款");
        }
        if (!Integer.valueOf(1).equals(claim.getPayStatus())) {
            throw new BusinessException(201, "只有已付款的报销单可以撤销付款");
        }
        int updated = claimMapper.update(null, new LambdaUpdateWrapper<ExpenseClaim>()
                .eq(ExpenseClaim::getId, id)
                .eq(ExpenseClaim::getStatus, ExpenseClaimStatus.APPROVED.code())
                .eq(ExpenseClaim::getPayStatus, 1)
                .set(ExpenseClaim::getPayStatus, 0)
                .set(ExpenseClaim::getPaidTime, null)
                .set(ExpenseClaim::getPaidBy, null));
        if (updated == 0) {
            ExpenseClaim current = claimMapper.selectById(id);
            if (current == null || !Integer.valueOf(0).equals(current.getPayStatus())) {
                throw new BusinessException(201, "单据状态已变化，请刷新后重试");
            }
        }
        return claimService.detail(claim.getApplicantId(), id);
    }

    @Override
    public List<SysDept> enabledDepts() {
        return userMapper.selectEnabledDepts();
    }

    @Override
    public ExpenseStatSummaryVo summary(ExpenseStatQueryVo query, DataScope scope) {
        LocalDate now = LocalDate.now();
        Date yearStart = atStartOfDay(now.withDayOfYear(1));
        Date monthStart = atStartOfDay(now.withDayOfMonth(1));
        ExpenseStatSummaryVo summary = ledgerMapper.selectStatSummary(query, scope, yearStart, monthStart);
        return summary == null ? new ExpenseStatSummaryVo() : normalize(summary);
    }

    @Override
    public List<ExpenseStatRowVo> monthlyByType(ExpenseStatQueryVo query, DataScope scope) {
        List<ExpenseStatRowVo> rows = ledgerMapper.selectMonthlyByType(query, scope);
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
        ExpenseClaim claim = claimMapper.selectById(id);
        if (claim == null || !inScope(claim, scope)) {
            throw new BusinessException(201, "报销单不存在");
        }
        return claim;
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
