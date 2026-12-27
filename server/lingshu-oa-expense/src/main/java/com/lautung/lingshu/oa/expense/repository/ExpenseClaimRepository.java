package com.lautung.lingshu.oa.expense.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.expense.mapper.ExpenseClaimMapper;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimStatus;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimVo;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Date;
import java.util.Optional;

/**
 * 报销单头持久化入口（#452，ADR 0086）：本人分页、单头行锁与状态/付款 CAS 收在这里，
 * service/application/attachment 不再构造 Wrapper。{@code update(entity, wrapper)} 传非空
 * 实体壳，让公共字段 handler 刷新 {@code update_time}（ADR 0031，#504）。
 */
@Repository
public class ExpenseClaimRepository extends CrudRepository<ExpenseClaimMapper, ExpenseClaim> {

    /**
     * 锁住单头行（#398/ADR 0086）：草稿改/删与提交事务内第一条 DB 语句必须是本方法，
     * 本方法内部也不得前置普通读（否则 InnoDB REPEATABLE READ 提前定格读视图）。
     */
    public Optional<ExpenseClaim> lockByIdForUpdate(Long id) {
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /** 我的报销单分页：只读本人、可选状态筛选，{@code submit_time DESC, id DESC}。 */
    public IPage<ExpenseClaimVo> pageMyClaims(Page<ExpenseClaimVo> page, Long applicantId,
                                              ExpenseClaimQueryVo query) {
        return baseMapper.selectMyClaimPage(page, applicantId, query);
    }

    /** 改草稿 CAS：本人且处于可编辑状态才刷新事由/合计/部门快照，返回影响行数。 */
    public int updateDraft(Long id, Long applicantId, String reason, BigDecimal totalAmount,
                           Long deptId) {
        return baseMapper.update(new ExpenseClaim(), new LambdaUpdateWrapper<ExpenseClaim>()
                .eq(ExpenseClaim::getId, id)
                .eq(ExpenseClaim::getApplicantId, applicantId)
                .in(ExpenseClaim::getStatus, ExpenseClaimStatus.submittableCodes())
                .set(ExpenseClaim::getReason, reason)
                .set(ExpenseClaim::getTotalAmount, totalAmount)
                .set(ExpenseClaim::getDeptId, deptId));
    }

    /** 删草稿 CAS：本人且仍是给定状态才逻辑删，返回影响行数。 */
    public int deleteDraft(Long id, Long applicantId, ExpenseClaimStatus status) {
        return baseMapper.delete(new LambdaQueryWrapper<ExpenseClaim>()
                .eq(ExpenseClaim::getId, id)
                .eq(ExpenseClaim::getApplicantId, applicantId)
                .eq(ExpenseClaim::getStatus, status.code()));
    }

    /** 提交 CAS：可提交状态 → 审批中并写入提交快照，返回影响行数。 */
    public int casMarkSubmitted(Long id, ExpenseClaim snapshot, Date submitTime) {
        return baseMapper.update(new ExpenseClaim(), new LambdaUpdateWrapper<ExpenseClaim>()
                .eq(ExpenseClaim::getId, id)
                .in(ExpenseClaim::getStatus, ExpenseClaimStatus.submittableCodes())
                .set(ExpenseClaim::getStatus, ExpenseClaimStatus.SUBMITTED.code())
                .set(ExpenseClaim::getDeptId, snapshot.getDeptId())
                .set(ExpenseClaim::getTotalAmount, snapshot.getTotalAmount())
                .set(ExpenseClaim::getSubmitTime, submitTime));
    }

    /** 终态 CAS：审批中 → {@code target}，返回影响行数。 */
    public int casMarkTerminal(Long id, ExpenseClaimStatus target, Date finishTime) {
        return baseMapper.update(new ExpenseClaim(), new LambdaUpdateWrapper<ExpenseClaim>()
                .eq(ExpenseClaim::getId, id)
                .eq(ExpenseClaim::getStatus, ExpenseClaimStatus.SUBMITTED.code())
                .set(ExpenseClaim::getStatus, target.code())
                .set(ExpenseClaim::getFinishTime, finishTime));
    }

    /** 付款登记 CAS：已通过且未付 → 已付，返回影响行数。 */
    public int markPaid(Long id, Long operatorUserId, Date paidTime) {
        return baseMapper.update(new ExpenseClaim(), new LambdaUpdateWrapper<ExpenseClaim>()
                .eq(ExpenseClaim::getId, id)
                .eq(ExpenseClaim::getStatus, ExpenseClaimStatus.APPROVED.code())
                .eq(ExpenseClaim::getPayStatus, 0)
                .set(ExpenseClaim::getPayStatus, 1)
                .set(ExpenseClaim::getPaidTime, paidTime)
                .set(ExpenseClaim::getPaidBy, operatorUserId));
    }

    /** 撤销付款 CAS：已通过且已付 → 未付并清空付款时间/付款人，返回影响行数。 */
    public int clearPaid(Long id) {
        return baseMapper.update(new ExpenseClaim(), new LambdaUpdateWrapper<ExpenseClaim>()
                .eq(ExpenseClaim::getId, id)
                .eq(ExpenseClaim::getStatus, ExpenseClaimStatus.APPROVED.code())
                .eq(ExpenseClaim::getPayStatus, 1)
                .set(ExpenseClaim::getPayStatus, 0)
                .set(ExpenseClaim::getPaidTime, null)
                .set(ExpenseClaim::getPaidBy, null));
    }
}
