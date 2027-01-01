package com.lautung.lingshu.oa.vo.support;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;

/**
 * 列表查询的时间范围参数解析（#639 T03/#647）。
 *
 * <p>MySQL/H2 会把字符串隐式转成 datetime 比较，PostgreSQL 的 {@code timestamp >= varchar}
 * 没有运算符；列表 API 的 {@code createTimeBegin}/{@code createTimeEnd} 保持字符串入参，
 * 查询时统一解析为 JDBC {@link Timestamp} 绑定。支持 {@code yyyy-MM-dd}（按当天 00:00:00）
 * 与 {@code yyyy-MM-dd HH:mm:ss}。
 */
public final class TimestampParam {

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);

    private TimestampParam() {
    }

    public static Timestamp parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        try {
            if (value.length() == 10) {
                return Timestamp.valueOf(LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE)
                        .atStartOfDay());
            }
            return Timestamp.valueOf(LocalDateTime.parse(value, DATE_TIME));
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException("时间格式无效：" + raw, invalid);
        }
    }
}
