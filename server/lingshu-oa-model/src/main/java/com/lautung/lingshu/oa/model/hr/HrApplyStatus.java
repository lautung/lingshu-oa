package com.lautung.lingshu.oa.model.hr;

import java.util.List;

/**
 * 人事单据状态档（#379，ADR 0071/0075）：调岗单与离职单共用 0/1/2/-1/-2，与请假/加班、
 * 报销同形状。
 *
 * <p>库内仍存 int（实体与 DDL 不变），映射只发生在适配器的边界（{@link #fromCode}）；
 * 可编辑/可提交与 CAS 的 IN 列表由本枚举唯一回答。草稿/拒绝/撤回可改可重提；
 * 审批中不可删改；通过后锁定不可重提。
 *
 * <p>本枚举不做审批结果映射：APPROVED → 通过、REJECTED → 拒绝、WITHDRAWN → 撤回
 * 由 {@code hr/application/HrDocumentLifecycle} 唯一拥有。
 */
public enum HrApplyStatus {

    /** 草稿：人事保存未提交。 */
    DRAFT(0),

    /** 审批中：已发起，单据在途。 */
    SUBMITTED(1),

    /** 通过：审批终态，调岗已回写档案 / 离职已置离职并停用账号。 */
    APPROVED(2),

    /** 拒绝：可改后重提（单据号不变）。 */
    REJECTED(-1),

    /** 撤回：可改后重提（单据号不变）。 */
    WITHDRAWN(-2);

    private static final List<Integer> SUBMITTABLE_CODES =
            List.of(DRAFT.code, REJECTED.code, WITHDRAWN.code);

    private final int code;

    HrApplyStatus(int code) {
        this.code = code;
    }

    /** 库内档位（实体与 DDL 的 int 值）。 */
    public int code() {
        return code;
    }

    /** 库内档位 → 枚举；未知值（含 null）返回 {@code null}，由调用方按「状态不合法」处理。 */
    public static HrApplyStatus fromCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (HrApplyStatus status : values()) {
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

    /** 仅草稿可删（#379）：拒绝/撤回只能编辑重提，不能删除单据。 */
    public boolean isDeletable() {
        return this == DRAFT;
    }

    /** 可编辑/可提交的库内档位（CAS 的 IN 列表唯一来源）。 */
    public static List<Integer> submittableCodes() {
        return SUBMITTABLE_CODES;
    }
}
