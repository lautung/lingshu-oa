package com.lautung.lingshu.oa.expense.application;

import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimStatus;

/**
 * 报销单最小视图（#385，ADR 0075 形状的 expense 副本）：生命周期 module 只认标识、单据载体
 * 与状态。
 */
public record ExpenseSubmitSnapshot(ExpenseClaim claim, Long id, Long applicantId,
                                    ExpenseClaimStatus status) {
}
