package com.lautung.lingshu.oa.vo.support;

import com.lautung.lingshu.oa.vo.process.ProcessQueryVo;
import com.lautung.lingshu.oa.vo.system.SysLoginLogQueryVo;
import com.lautung.lingshu.oa.vo.system.SysOperLogQueryVo;
import com.lautung.lingshu.oa.vo.system.SysUserQueryVo;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 时间范围入参四个 QueryVo 共享同一解析与校验（#639 review）：API 字段名与 MyBatis 属性名不变。
 */
class CreateTimeRangeQueryVoTest {

    @Test
    void parsesDateOnlyAndDateTimeBoundsWithSharedSemantics() {
        SysUserQueryVo user = new SysUserQueryVo();
        user.setCreateTimeBegin("2026-05-01");
        user.setCreateTimeEnd("2026-05-02 12:34:56");

        assertEquals(Timestamp.valueOf(LocalDateTime.of(2026, 5, 1, 0, 0)),
                user.getCreateTimeBeginTimestamp());
        assertEquals(Timestamp.valueOf(LocalDateTime.of(2026, 5, 2, 12, 34, 56)),
                user.getCreateTimeEndTimestamp());
        assertEquals("2026-05-01", user.getCreateTimeBegin());
        assertEquals("2026-05-02 12:34:56", user.getCreateTimeEnd());

        ProcessQueryVo process = new ProcessQueryVo();
        process.setCreateTimeBegin(" 2026-06-01 ");
        assertEquals(Timestamp.valueOf("2026-06-01 00:00:00"),
                process.getCreateTimeBeginTimestamp());
    }

    @Test
    void blankBoundsRemainNullForAllQueryVos() {
        CreateTimeRangeQueryVo[] vos = {
                new ProcessQueryVo(), new SysLoginLogQueryVo(),
                new SysOperLogQueryVo(), new SysUserQueryVo()
        };
        for (CreateTimeRangeQueryVo vo : vos) {
            assertNull(vo.getCreateTimeBeginTimestamp());
            assertNull(vo.getCreateTimeEndTimestamp());
            vo.setCreateTimeBegin("   ");
            vo.setCreateTimeEnd("");
            assertNull(vo.getCreateTimeBeginTimestamp());
            assertNull(vo.getCreateTimeEndTimestamp());
            vo.validateTimeRange();
        }
    }

    @Test
    void invalidRangeThrowsNamedValidationFailure() {
        SysLoginLogQueryVo query = new SysLoginLogQueryVo();
        query.setCreateTimeEnd("2026/06/01");

        IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class,
                query::validateTimeRange);
        assertTrue(invalid.getMessage().startsWith("时间格式无效"), invalid.getMessage());
    }
}
