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
 * 报销单头（#383/#384，ADR 0072）：基础 CRUD、我的报销单只读分页与一行锁定读。
 *
 * <p>列表构造上只读本人（{@code applicant_id} 由会话取，不接受请求参数），存活过滤
 * 显式写在 SQL 里（ADR 0050）；明细/发票与审批摘要不在本 SQL 里拼，由 service 按单装配。
 */
@Mapper
public interface ExpenseClaimMapper extends BaseMapper<ExpenseClaim> {

    /**
     * 锁住报销单头行（#398，CODING_STANDARDS 并发节「获锁前无非锁读」）：草稿改/删与提交的
     * {@code REQUIRES_NEW} 事务必须把本查询放在<em>第一条 DB 语句</em>，之后再读明细/发票。
     *
     * <p>先做普通 {@code selectById} 会让 InnoDB {@code REPEATABLE READ} 提前定格读视图，
     * 获锁后的普通读仍是旧快照：并发两次改草稿会漏删对方新建的明细（合计与统计明细之和永久
     * 不一致），提交则可能带上旧事由/旧明细/旧发票进审批。已软删的行锁不到。
     */
    ExpenseClaim selectByIdForUpdate(@Param("id") Long id);

    /** 我的报销单分页（只读本人，按状态可选过滤，单号倒序）。 */
    IPage<ExpenseClaimVo> selectMyClaimPage(Page<ExpenseClaimVo> page,
                                            @Param("applicantId") Long applicantId,
                                            @Param("query") ExpenseClaimQueryVo query);
}
