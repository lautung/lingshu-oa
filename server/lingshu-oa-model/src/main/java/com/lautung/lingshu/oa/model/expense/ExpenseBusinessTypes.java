package com.lautung.lingshu.oa.model.expense;

/**
 * 报销域的业务键（ADR 0067 值域 {@code <域>.<单据>}）：报销单一个，供
 * {@code BusinessApprovalStarter/Callback/Reader}、{@code oa_business_template} 映射
 * 与发票业务附件常量共同引用。
 */
public final class ExpenseBusinessTypes {

    /** 报销单（提交即发起审批，终态单向回写单据）。 */
    public static final String CLAIM = "expense.claim";

    /** 发票文件附件的业务类型（ADR 0072）：{@code business_id = expense_invoice.id}。 */
    public static final String INVOICE_ATTACHMENT = "expense.invoice";

    private ExpenseBusinessTypes() {
    }
}
