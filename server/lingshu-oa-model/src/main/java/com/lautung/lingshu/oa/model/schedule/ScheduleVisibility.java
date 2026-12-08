package com.lautung.lingshu.oa.model.schedule;

/**
 * 日程/会议域的可见性与受邀响应档（#388，ADR 0080 §2）。
 *
 * <p>可见性三档决定他人「同事忙闲」能看到什么：私有完全隐身、仅参与者只给「忙碌」时段、
 * 全员公开给标题/时间/参与者。受邀响应三档决定该日程是否锁住他人忙闲：只有组织者本人与
 * 已接受的受邀人计入忙碌（待确认与已拒绝不锁）。
 */
public final class ScheduleVisibility {

    /** 私有：仅组织者本人可见，对他人忙闲完全隐身。 */
    public static final int PRIVATE = 0;

    /** 仅参与者可见（默认）：受邀人看全貌，其他人只看到「忙碌」时段。 */
    public static final int PARTICIPANTS = 1;

    /** 全员公开：全员可读标题、时间与参与者。 */
    public static final int PUBLIC = 2;

    /** 日程状态：正常。 */
    public static final int EVENT_ACTIVE = 1;

    /** 日程状态：已取消。 */
    public static final int EVENT_CANCELED = -3;

    /** 受邀响应：待确认（不锁他人忙闲）。 */
    public static final int RESPONSE_PENDING = 0;

    /** 受邀响应：已接受（计入忙闲）。 */
    public static final int RESPONSE_ACCEPTED = 1;

    /** 受邀响应：已拒绝（不锁他人忙闲）。 */
    public static final int RESPONSE_DECLINED = 2;

    /** 是否三档可见性之一。 */
    public static boolean isValidVisibility(Integer visibility) {
        return visibility != null
                && (visibility == PRIVATE || visibility == PARTICIPANTS || visibility == PUBLIC);
    }

    /** 是否三档响应之一。 */
    public static boolean isValidResponse(Integer responseStatus) {
        return responseStatus != null
                && (responseStatus == RESPONSE_PENDING
                || responseStatus == RESPONSE_ACCEPTED
                || responseStatus == RESPONSE_DECLINED);
    }

    private ScheduleVisibility() {
    }
}
