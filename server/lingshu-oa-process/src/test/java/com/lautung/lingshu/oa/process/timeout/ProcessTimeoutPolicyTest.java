package com.lautung.lingshu.oa.process.timeout;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 自然时长换算（#603）：按收到时间精确加小时，周末与节假日不折算。 */
class ProcessTimeoutPolicyTest {

    @Test
    void addsNaturalHoursAcrossWeekendWithoutWorkingDayShift() {
        // 2026-01-02 是周五；48 小时自然时长落在周日 10:00，不跳过周末顺延到周一。
        Date friday = Date.from(Instant.parse("2026-01-02T10:00:00Z"));
        Date due = ProcessTimeoutPolicy.dueAt(friday, 48);
        assertEquals(Date.from(Instant.parse("2026-01-04T10:00:00Z")), due);
        assertEquals(48L * 3_600_000L, due.getTime() - friday.getTime());
    }

    @Test
    void supportsPresetAndCustomHoursAndNullInput() {
        Date received = Date.from(Instant.parse("2026-03-02T08:30:00Z"));
        assertEquals(Date.from(Instant.parse("2026-03-02T20:30:00Z")),
                ProcessTimeoutPolicy.dueAt(received, 12));
        assertEquals(Date.from(Instant.parse("2026-03-03T08:30:00Z")),
                ProcessTimeoutPolicy.dueAt(received, 24));
        assertEquals(Date.from(Instant.parse("2026-03-05T08:30:00Z")),
                ProcessTimeoutPolicy.dueAt(received, 72));
        assertNull(ProcessTimeoutPolicy.dueAt(null, 24));
    }
}
