package com.lautung.lingshu.oa.expense.repository;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.expense.mapper.ExpenseLedgerMapper;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.expense.ExpenseLedgerQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseLedgerVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatRowVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatSummaryVo;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.List;

/**
 * 报销台账与统计只读入口（#452，ADR 0086）：五档数据范围与时间参数原样透传给
 * {@link ExpenseLedgerMapper} 的 XML 语句（{@code scopeFilter} 语义不变）。
 */
@Repository
public class ExpenseLedgerRepository extends CrudRepository<ExpenseLedgerMapper, ExpenseClaim> {

    /** 台账分页（只读已提交单据，按提交时间倒序）。 */
    public IPage<ExpenseLedgerVo> pageLedger(Page<ExpenseLedgerVo> page,
                                             ExpenseLedgerQueryVo query, DataScope scope) {
        return baseMapper.selectLedgerPage(page, query, scope);
    }

    /** 汇总卡：本月/本年已通过金额与已通过待付款金额。 */
    public ExpenseStatSummaryVo statSummary(ExpenseStatQueryVo query, DataScope scope,
                                            Date yearStart, Date monthStart) {
        return baseMapper.selectStatSummary(query, scope, yearStart, monthStart);
    }

    /** 月度 × 费用类型矩阵。 */
    public List<ExpenseStatRowVo> monthlyByType(ExpenseStatQueryVo query, DataScope scope) {
        return baseMapper.selectMonthlyByType(query, scope);
    }
}
