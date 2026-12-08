package com.lautung.lingshu.oa.expense.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseLedgerQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseLedgerVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatRowVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatSummaryVo;

import java.util.List;

/**
 * 报销台账与统计（#386，ADR 0072）：全部读写按五档 {@code DataScope}（单头 dept_id +
 * applicant_id）；台账永不返回草稿；付款登记只作用于已通过单据，不改审批状态机。
 */
public interface ExpenseLedgerService {

    /** 台账分页（只读已提交单据）。 */
    IPage<ExpenseLedgerVo> page(Page<ExpenseLedgerVo> page, ExpenseLedgerQueryVo query,
                                DataScope scope);

    /** 后台详情（同五档范围；范围外与不存在同文案）。 */
    ExpenseClaimVo detail(Long id, DataScope scope);

    /** 付款登记：仅已通过且范围内；已付重复登记幂等。 */
    ExpenseClaimVo pay(Long id, Long operatorUserId, DataScope scope);

    /** 付款撤销：仅已付且范围内；清空付款字段，不改审批状态。 */
    ExpenseClaimVo unpay(Long id, DataScope scope);

    /** 统计汇总卡。 */
    ExpenseStatSummaryVo summary(ExpenseStatQueryVo query, DataScope scope);

    /** 月度 × 费用类型矩阵（已补字典标签）。 */
    List<ExpenseStatRowVo> monthlyByType(ExpenseStatQueryVo query, DataScope scope);

    /** 部门筛选下拉：启用且未删的部门（扁平）；只判台账页授予，不套数据范围。 */
    List<SysDept> enabledDepts();
}
