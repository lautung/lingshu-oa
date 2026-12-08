package com.lautung.lingshu.oa.expense.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.expense.ExpenseLedgerQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseLedgerVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatRowVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatSummaryVo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Date;

/**
 * 报销台账与统计读（#386，ADR 0072/0053/0057）：五档数据范围落单头 {@code dept_id} +
 * {@code applicant_id}。台账永不返回草稿（{@code status != 0}）。
 */
@Mapper
public interface ExpenseLedgerMapper extends BaseMapper<ExpenseClaim> {

    /** 台账分页（只读已提交单据，按提交时间倒序）。 */
    IPage<ExpenseLedgerVo> selectLedgerPage(Page<ExpenseLedgerVo> page,
                                            @Param("query") ExpenseLedgerQueryVo query,
                                            @Param("scope") DataScope scope);

    /** 汇总卡：本月/本年已通过金额与已通过待付款金额。 */
    ExpenseStatSummaryVo selectStatSummary(@Param("query") ExpenseStatQueryVo query,
                                           @Param("scope") DataScope scope,
                                           @Param("yearStart") Date yearStart,
                                           @Param("monthStart") Date monthStart);

    /** 月度 × 费用类型矩阵。 */
    java.util.List<ExpenseStatRowVo> selectMonthlyByType(@Param("query") ExpenseStatQueryVo query,
                                                  @Param("scope") DataScope scope);
}
