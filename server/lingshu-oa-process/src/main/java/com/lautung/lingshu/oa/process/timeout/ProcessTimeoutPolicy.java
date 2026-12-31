package com.lautung.lingshu.oa.process.timeout;

import java.util.Date;

/**
 * 审批任务超时时限换算（#603，审批二期 P5a）：自然时长，从任务收到时间起按小时精确相加，
 * 不折算工作日、不跳过周末或节假日，也不包含自动审批。
 */
public final class ProcessTimeoutPolicy {

    private static final long MILLIS_PER_HOUR = 3_600_000L;

    private ProcessTimeoutPolicy() {
    }

    /** 到期时刻 = 任务收到时间 + 自然小时数。 */
    public static Date dueAt(Date receivedAt, int hours) {
        if (receivedAt == null) {
            return null;
        }
        return new Date(receivedAt.getTime() + hours * MILLIS_PER_HOUR);
    }
}
