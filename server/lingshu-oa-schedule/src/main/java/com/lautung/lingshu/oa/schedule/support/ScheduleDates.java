package com.lautung.lingshu.oa.schedule.support;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;

import java.time.DateTimeException;
import java.time.LocalDate;

/**
 * 日程/会议室日期边界安全计算（#505）：极端日期溢出统一翻成命名 201「日期超出支持范围」，
 * 不让 {@link DateTimeException} 漏成全局 500。会议预约与个人日程共用同一口径。
 */
public final class ScheduleDates {

    private ScheduleDates() {
    }

    public static LocalDate plusDaysGuarded(LocalDate date, long days) {
        try {
            return date.plusDays(days);
        } catch (DateTimeException overflow) {
            throw new BusinessException(201, "日期超出支持范围");
        }
    }
}
