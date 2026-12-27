package com.lautung.lingshu.oa.expense.application;

import com.lautung.lingshu.oa.expense.repository.ExpenseUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimStatus;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.process.business.BusinessApprovalStarter;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalStart;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.util.Date;

/**
 * 报销单生命周期 module（#385，ADR 0075 形状的 expense 副本）：一张报销单从草稿到审批终态的
 * 共同过程。
 *
 * <p>module 拥有提交编排（领域校验 → 定稿快照 → 状态 CAS → 起审批 + 附件快照复制）、同键重放
 * 识别、终态回写仲裁（同值 no-op、异值 201、CAS 0 行重读）、提交的事务边界与冲突重读，以及
 * 审批结果到单据状态的映射。领域差异全部经 {@link ExpenseSubmitter} 交回适配器。
 *
 * <p>归属是「本人」：加载与提交都以当前用户 == 单据申请人为前提（与人事的「范围内」不同）。
 *
 * <p>提交用程序化事务包住「状态 CAS + 起审批」：唯一索引冲突时该事务已回滚，随后在
 * <em>事务外</em>按提交标识重读——只有同一单据的同一在途提交才返回原审批，其余按 201
 * 命名拒绝。事务边界归 module 自己（{@code REQUIRES_NEW}）。
 */
@Service
public class ExpenseDocumentLifecycle {

    private final BusinessApprovalStarter approvalStarter;

    private final BusinessApprovalReader approvalReader;

    private final ExpenseUserRepository userRepository;

    private final TransactionTemplate transactions;

    public ExpenseDocumentLifecycle(BusinessApprovalStarter approvalStarter,
                                    BusinessApprovalReader approvalReader,
                                    ExpenseUserRepository userRepository,
                                    PlatformTransactionManager transactionManager) {
        this.approvalStarter = approvalStarter;
        this.approvalReader = approvalReader;
        this.userRepository = userRepository;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * 提交：在 {@code REQUIRES_NEW} 事务内先<em>锁定并重读</em>单头（首条 DB 语句），再做领域复核、
     * 状态 CAS，最后起审批（携带待快照的发票附件 id）。唯一索引冲突在事务回滚后、于事务外重读
     * 同一提交标识。
     *
     * <p>#398 HIGH-3：事务外的那次 {@code loadOwn} 只用于「快速给出 201 文案」（审批中/已通过）；
     * 真正的校验、合计重算与摘要文案一律基于锁后重读的最新单据——否则并发 {@code updateDraft}
     * 提交后，审批单会带着旧事由、旧明细与旧发票附件进入流程。
     */
    public boolean submit(ExpenseSubmitter submitter, Long applicantId, Long id,
                          String rawIdempotencyKey) {
        String idempotencyKey = requireIdempotencyKey(rawIdempotencyKey);
        ExpenseSubmitSnapshot preflight = submitter.loadOwn(applicantId, id);
        if (preflight.status() == ExpenseClaimStatus.SUBMITTED) {
            if (approvalReader.inFlightSubmissionProcessId(
                    submitter.businessType(), id, applicantId, idempotencyKey) != null) {
                return false;
            }
            throw new BusinessException(201, "单据已在审批中");
        }
        if (preflight.status() == null || !preflight.status().isSubmittable()) {
            throw new BusinessException(201, "单据已通过，不能重新提交");
        }

        SysUser applicant = requireApplicant(applicantId);
        try {
            transactions.executeWithoutResult(status -> {
                // 首条 DB 语句即单头行锁：先普通读会定格 REPEATABLE READ 读视图，
                // 锁后仍读到并发改草稿之前的明细/发票（#398 HIGH-3）。
                ExpenseSubmitSnapshot locked = submitter.lockOwnForSubmit(applicantId, id);
                if (locked.status() == null || !locked.status().isSubmittable()) {
                    throw new BusinessException(201, "单据状态已变化，请刷新后重试");
                }
                ExpenseSubmitPlan plan = submitter.prepareSubmit(locked);
                requireCas(submitter.casMarkSubmitted(id, plan.snapshot(), new Date()));
                BusinessApprovalStart command = new BusinessApprovalStart(
                        applicant, submitter.businessType(), id, idempotencyKey,
                        plan.summaryText(), java.util.List.of(), plan.attachmentSnapshots());
                approvalStarter.start(command);
            });
        } catch (DuplicateKeyException conflict) {
            if (approvalReader.inFlightSubmissionProcessId(
                    submitter.businessType(), id, applicantId, idempotencyKey) != null) {
                return false;
            }
            throw new BusinessException(201, "提交标识已被使用");
        }
        return true;
    }

    /**
     * 审批终态回写仲裁：同值 no-op 成功、异值 201 回滚；审批中 → 终态的 CAS 0 行时重读，
     * 后到者若已是同一终态则 no-op。事务内首条 DB 查询与 CAS 0 行后的重读都走锁定当前读
     * （{@code FOR UPDATE}），避免 InnoDB REPEATABLE READ 下普通读仍停在旧 Read View 误报
     * 冲突。通过时在 CAS 之后调用提交方的域副作用，同一事务。
     */
    public void settle(ExpenseSubmitter submitter, Long businessId, BusinessApprovalOutcome outcome) {
        if (businessId == null || outcome == null) {
            throw new BusinessException(201, "报销单终态回写参数不完整");
        }
        // 锁序说明：审批终态回调所在事务已先持有 oa_process 行锁，本方法再锁 claim（process → claim），
        // 与提交的 claim → process 相反；但提交只发生在可提交状态、终态回写只发生在审批中，同一单据
        // 两路径状态互斥（与 HR 的 settle 先例一致），不会形成锁环。
        // 事务内首条 DB 查询即锁定读，避免 InnoDB REPEATABLE READ 提前建立读视图；
        // 后到者等待行锁释放后读到最新终态，直接进入同值 no-op 或异值冲突。
        ExpenseSubmitSnapshot document = submitter.loadForUpdate(businessId);
        if (document == null) {
            throw new BusinessException(201, "报销单不存在");
        }
        ExpenseClaimStatus target = terminalStatusOf(outcome);
        if (target == document.status()) {
            return;
        }
        if (document.status() != ExpenseClaimStatus.SUBMITTED) {
            throw new BusinessException(201, "报销单终态冲突");
        }
        int updated = submitter.casMarkTerminal(businessId, target, new Date());
        if (updated == 0) {
            ExpenseSubmitSnapshot current = submitter.loadForUpdate(businessId);
            if (current != null && current.status() == target) {
                return;
            }
            throw new BusinessException(201, "报销单终态冲突");
        }
        // 报销单通过后没有额外域回写（付款是独立财务动作，ADR 0072）。
    }

    /** 审批结果 → 单据终态的映射唯一 owner（回调不再各写一份 switch）。 */
    private static ExpenseClaimStatus terminalStatusOf(BusinessApprovalOutcome outcome) {
        return switch (outcome) {
            case APPROVED -> ExpenseClaimStatus.APPROVED;
            case REJECTED -> ExpenseClaimStatus.REJECTED;
            case WITHDRAWN -> ExpenseClaimStatus.WITHDRAWN;
        };
    }

    private static void requireCas(int updated) {
        if (updated == 0) {
            throw new BusinessException(201, "单据状态已变化，请刷新后重试");
        }
    }

    private static String requireIdempotencyKey(String rawIdempotencyKey) {
        if (rawIdempotencyKey == null || rawIdempotencyKey.trim().isEmpty()) {
            throw new BusinessException(201, "提交标识不能为空");
        }
        return rawIdempotencyKey.trim();
    }

    /** 申请人回查（发起人快照）；姓名缺失回退用户名。 */
    private SysUser requireApplicant(Long applicantId) {
        SysUser applicant = userRepository.getById(applicantId);
        if (applicant == null) {
            throw new BusinessException(201, "申请人不存在");
        }
        if (!StringUtils.hasText(applicant.getName())) {
            applicant.setName(applicant.getUsername());
        }
        return applicant;
    }
}
