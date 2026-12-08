package com.lautung.lingshu.oa.expense.approval;

import com.lautung.lingshu.oa.expense.application.ExpenseClaimSubmitter;
import com.lautung.lingshu.oa.expense.application.ExpenseDocumentLifecycle;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallback;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * 报销单审批回调（#385，ADR 0067）：审批终态时由 process 在动作同一事务内调用。
 *
 * <p>APPROVED → 2 已通过（锁定）；REJECTED → -1 已拒绝；WITHDRAWN → -2 已撤回（后两者可改后
 * 重提同一单据，单号不变）。同值幂等 no-op、异值回滚由 {@link ExpenseDocumentLifecycle} 仲裁。
 *
 * <p>{@code @Lazy} 注入 lifecycle：回调 bean → registry → ApprovalWriter →
 * BusinessApprovalStarter → lifecycle 会成环（先例 {@code HrTransferApprovalCallback}）。
 */
@Component
public class ExpenseClaimApprovalCallback implements BusinessApprovalCallback {

    private final ExpenseDocumentLifecycle lifecycle;

    private final ExpenseClaimSubmitter submitter;

    public ExpenseClaimApprovalCallback(@Lazy ExpenseDocumentLifecycle lifecycle,
                                        @Lazy ExpenseClaimSubmitter submitter) {
        this.lifecycle = lifecycle;
        this.submitter = submitter;
    }

    @Override
    public String businessType() {
        return ExpenseBusinessTypes.CLAIM;
    }

    @Override
    public void onTerminal(Long businessId, BusinessApprovalOutcome outcome) {
        lifecycle.settle(submitter, businessId, outcome);
    }
}
