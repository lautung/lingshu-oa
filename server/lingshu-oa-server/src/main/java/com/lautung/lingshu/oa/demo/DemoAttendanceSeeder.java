package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.demo.repository.DemoAttendanceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;

/**
 * 考勤演示节假日的运行期跨年补齐（#489）：V141 仅在 Flyway 首次迁移当年写入 9 条节假日，
 * 卷跨年后当年无演示节假日。启动时按当年补齐缺失日期，已存在的（含人工调整）保持原样。
 */
@Component
@Profile("demo")
public class DemoAttendanceSeeder {

    private static final Logger log = LoggerFactory.getLogger(DemoAttendanceSeeder.class);

    private static final int DAY_TYPE_REST = 1;
    private static final int DAY_TYPE_MAKEUP = 2;

    private record HolidayTemplate(int month, int day, String name, int dayType) {
    }

    private static final List<HolidayTemplate> YEARLY_HOLIDAYS = List.of(
            new HolidayTemplate(1, 1, "元旦", DAY_TYPE_REST),
            new HolidayTemplate(2, 15, "春节调休补班", DAY_TYPE_MAKEUP),
            new HolidayTemplate(5, 1, "劳动节", DAY_TYPE_REST),
            new HolidayTemplate(5, 2, "劳动节", DAY_TYPE_REST),
            new HolidayTemplate(5, 3, "劳动节", DAY_TYPE_REST),
            new HolidayTemplate(10, 1, "国庆节", DAY_TYPE_REST),
            new HolidayTemplate(10, 2, "国庆节", DAY_TYPE_REST),
            new HolidayTemplate(10, 3, "国庆节", DAY_TYPE_REST),
            new HolidayTemplate(10, 10, "国庆调休补班", DAY_TYPE_MAKEUP)
    );

    private final DemoAttendanceRepository attendanceRepository;

    public DemoAttendanceSeeder(DemoAttendanceRepository attendanceRepository) {
        this.attendanceRepository = attendanceRepository;
    }

    void seed() {
        seed(LocalDate.now());
    }

    void seed(LocalDate today) {
        try {
            int year = today.getYear();
            for (HolidayTemplate template : YEARLY_HOLIDAYS) {
                LocalDate date = LocalDate.of(year, template.month(), template.day());
                attendanceRepository.insertHolidayIfAbsent(date, template.name(), template.dayType());
            }
        } catch (RuntimeException e) {
            log.warn("Compose 演示考勤节假日补齐失败，演示栈继续: {}", e.getMessage(), e);
        }
    }
}
