package com.lautung.lingshu.oa.demo.mapper;

import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;

/**
 * 考勤演示节假日运行期补齐（#489，ADR 0086）：V141 只在建卷当年写入节假日，
 * 跨年后由运行期按当前年份补齐缺口，不覆盖已有日期。
 */
public interface DemoAttendanceMapper {

    int insertHolidayIfAbsent(
            @Param("holidayDate") LocalDate holidayDate,
            @Param("name") String name,
            @Param("dayType") int dayType);
}
