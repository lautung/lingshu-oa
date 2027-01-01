package com.lautung.lingshu.oa.attendance.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.attendance.mapper.AttendanceHolidayMapper;
import com.lautung.lingshu.oa.model.attendance.AttendanceHoliday;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.List;

/**
 * 全局节假日持久化入口（#450，ADR 0086）：管理页筛选分页、日期唯一校验与日历区间装载
 * 收在这里；实体不继承 {@code BaseEntity}，删除是物理硬删。
 */
@Repository
public class AttendanceHolidayRepository extends CrudRepository<AttendanceHolidayMapper, AttendanceHoliday> {

    /** 节假日分页：名称包含（原串）、类型相等，{@code holiday_date DESC}。 */
    public IPage<AttendanceHoliday> pageByFilter(Page<AttendanceHoliday> page,
                                                 String name, Integer dayType) {
        LambdaQueryWrapper<AttendanceHoliday> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(name)) {
            wrapper.apply("lower(name) like lower(concat('%', {0}, '%'))", name);
        }
        if (dayType != null) {
            wrapper.eq(AttendanceHoliday::getDayType, dayType);
        }
        wrapper.orderByDesc(AttendanceHoliday::getHolidayDate);
        return baseMapper.selectPage(page, wrapper);
    }

    /** 同日期节假日数；编辑时排除自身行。 */
    public long countByDateExcludingId(LocalDate date, Long excludeId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<AttendanceHoliday>()
                .eq(AttendanceHoliday::getHolidayDate, date)
                .ne(excludeId != null, AttendanceHoliday::getId, excludeId));
        return count == null ? 0L : count;
    }

    /** 区间内全部节假日（含首尾），供考勤日历一次装载。 */
    public List<AttendanceHoliday> listBetween(LocalDate startDate, LocalDate endDate) {
        return baseMapper.selectList(new LambdaQueryWrapper<AttendanceHoliday>()
                .ge(AttendanceHoliday::getHolidayDate, startDate)
                .le(AttendanceHoliday::getHolidayDate, endDate));
    }
}
