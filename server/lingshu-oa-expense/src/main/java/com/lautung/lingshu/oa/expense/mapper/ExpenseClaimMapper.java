package com.lautung.lingshu.oa.expense.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimVo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 报销单头（#383/#384，ADR 0072）：基础 CRUD + 我的报销单只读分页。
 *
 * <p>列表构造上只读本人（{@code applicant_id} 由会话取，不接受请求参数），存活过滤
 * 显式写在 SQL 里（ADR 0050）；明细/发票与审批摘要不在本 SQL 里拼，由 service 按单装配。
 */
@Mapper
public interface ExpenseClaimMapper extends BaseMapper<ExpenseClaim> {

    /** 我的报销单分页（只读本人，按状态可选过滤，单号倒序）。 */
    IPage<ExpenseClaimVo> selectMyClaimPage(Page<ExpenseClaimVo> page,
                                            @Param("applicantId") Long applicantId,
                                            @Param("query") ExpenseClaimQueryVo query);
}
