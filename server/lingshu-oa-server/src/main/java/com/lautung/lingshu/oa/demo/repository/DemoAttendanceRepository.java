package com.lautung.lingshu.oa.demo.repository;

import com.lautung.lingshu.oa.demo.mapper.DemoAttendanceMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;

/**
 * 考勤演示节假日持久化入口（#489，ADR 0086）。
 */
@Repository
public class DemoAttendanceRepository {

    private final DemoAttendanceMapper attendanceMapper;

    public DemoAttendanceRepository(DemoAttendanceMapper attendanceMapper) {
        this.attendanceMapper = attendanceMapper;
    }

    public int insertHolidayIfAbsent(LocalDate holidayDate, String name, int dayType) {
        return attendanceMapper.insertHolidayIfAbsent(holidayDate, name, dayType);
    }
}
