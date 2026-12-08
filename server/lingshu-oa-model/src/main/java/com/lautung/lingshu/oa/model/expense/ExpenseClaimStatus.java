package com.lautung.lingshu.oa.model.expense;

import java.util.List;

/**
 * 报销单状态档（#383，ADR 0072）：与人事/考勤单据同形状 0/1/2/-1/-2，文案是报销域自己的。
 *
 * <p>库内仍存 int（实体与 DDL 不变），映射只在适配器边界发生（{@link #fromCode}）；
 * 可编辑/可提交与 CAS 的 IN 列表由本枚举唯一回答。草稿/拒绝/撤回可改可重提；
 * 审批中不可删改；通过后锁定不可重提。
 *
 * <p>本枚举不做审批结果映射：APPROVED → 通过、REJECTED → 拒绝、WITHDRAWN → 撤回
 * 由 {@code expense/application/ExpenseDocumentLifecycle} 唯一拥有。
 */
public enum ExpenseClaimStatus {

    /** 草稿：本人保存未提交，只出现在「我的报销单」。 */
    DRAFT(0),

    /** 审批中：已发起，单据在途。 */
    SUBMITTED(1),

    /** 通过：审批终态，锁定不可改、不可重提。 */
    APPROVED(2),

    /** 拒绝：可改后重提（单号不变）。 */
    REJECTED(-1),

    /** 撤回：可改后重提（单号不变）。 */
    WITHDRAWN(-2);

    private static final List<Integer> SUBMITTABLE_CODES =
            List.of(DRAFT.code, REJECTED.code, WITHDRAWN.code);

    private final int code;

    ExpenseClaimStatus(int code) {
        this.code = code;
    }

    /** 库内档位（实体与 DDL 的 int 值）。 */
    public int code() {
        return code;
    }

    /** 库内档位 → 枚举；未知值（含 null）返回 {@code null}，由调用方按「状态不合法」处理。 */
    public static ExpenseClaimStatus fromCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (ExpenseClaimStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        return null;
    }

    /** 草稿/拒绝/撤回 → 可以编辑或提交（审批中与通过都不行）。 */
    public boolean isSubmittable() {
        return this == DRAFT || this == REJECTED || this == WITHDRAWN;
    }

    /** 编辑与提交同档：草稿/拒绝/撤回可改后重提；审批中与通过锁定。 */
    public boolean isEditable() {
        return isSubmittable();
    }

    /** 仅草稿可删（ADR 0072）：拒绝/撤回只能编辑重提，不能删除单据。 */
    public boolean isDeletable() {
        return this == DRAFT;
    }

    /** 可编辑/可提交的库内档位（CAS 的 IN 列表唯一来源）。 */
    public static List<Integer> submittableCodes() {
        return SUBMITTABLE_CODES;
    }
}
