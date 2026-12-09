package com.lautung.lingshu.oa.model.schedule;

import java.util.List;

/**
 * 会议室预约状态档（#388，ADR 0080）：无草稿态，提交即占坑。
 *
 * <p>占用集合是 {@link #occupyingCodes()}（1 审批中 / 2 已生效）；拒绝、撤回与取消都释放时段，
 * 其中拒绝与撤回可同单改期重提，取消是终态不可恢复。「已结束」不落库，由读侧按
 * {@code status = 2 && end_time <= now} 派生（{@link #isFinished}）。
 */
public enum MeetingBookingStatus {

    /** 审批中：可空关联日程；可空关联日程变更；计入占用。 */
    SUBMITTED(1),

    /** 已生效：免审直入或审批通过回写；计入占用。 */
    ACTIVE(2),

    /** 已拒绝：释放时段，可改期后同单重提。 */
    REJECTED(-1),

    /** 已撤回：释放时段，可改期后同单重提。 */
    WITHDRAWN(-2),

    /** 已取消：终态不可恢复，释放时段。 */
    CANCELED(-3);

    private static final List<Integer> OCCUPYING_CODES = List.of(SUBMITTED.code, ACTIVE.code);

    private final int code;

    MeetingBookingStatus(int code) {
        this.code = code;
    }

    /** 库内档位（实体与 DDL 的 int 值）。 */
    public int code() {
        return code;
    }

    /** 库内档位 → 枚举；未知值（含 null）返回 {@code null}，由调用方按「状态不合法」处理。 */
    public static MeetingBookingStatus fromCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (MeetingBookingStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        return null;
    }

    /** 是否计入占用集合（判重与时间轴都只看这两档）。 */
    public boolean isOccupying() {
        return this == SUBMITTED || this == ACTIVE;
    }

    /** 拒绝/撤回可改期后同单重提；取消是终态。 */
    public boolean isSubmittable() {
        return this == REJECTED || this == WITHDRAWN;
    }

    /** 占用集合的库内档位（判重 SQL 的 IN 列表唯一来源）。 */
    public static List<Integer> occupyingCodes() {
        return OCCUPYING_CODES;
    }
}
