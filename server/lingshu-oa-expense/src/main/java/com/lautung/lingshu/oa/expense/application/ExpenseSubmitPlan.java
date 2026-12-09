package com.lautung.lingshu.oa.expense.application;

import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.vo.process.BusinessAttachmentSnapshot;

/**
 * 提交计划（#385，ADR 0075 形状的 expense 副本）：提交前领域校验之后给出的「要落库的载荷」、
 * 「审批摘要文案」与「待快照的业务附件来源」。
 */
public record ExpenseSubmitPlan(ExpenseClaim snapshot, String summaryText,
                                java.util.List<BusinessAttachmentSnapshot> attachmentSnapshots) {
}
