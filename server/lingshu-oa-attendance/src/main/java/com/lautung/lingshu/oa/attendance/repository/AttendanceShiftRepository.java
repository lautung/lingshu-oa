package com.lautung.lingshu.oa.attendance.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.attendance.mapper.AttendanceShiftMapper;
import com.lautung.lingshu.oa.model.attendance.AttendanceShift;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.List;

/**
 * 班次持久化入口（#450，ADR 0086）：管理分页、选项列表与完整表单覆盖（午休显式
 * set NULL）收在这里。
 */
@Repository
public class AttendanceShiftRepository extends CrudRepository<AttendanceShiftMapper, AttendanceShift> {

    /** 班次分页：名称包含（原串），{@code id ASC}。 */
    public IPage<AttendanceShift> pageByFilter(Page<AttendanceShift> page, String name) {
        LambdaQueryWrapper<AttendanceShift> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(name)) {
            wrapper.apply("LOWER(name) LIKE LOWER(CONCAT('%', {0}, '%'))", name);
        }
        wrapper.orderByAsc(AttendanceShift::getId);
        return baseMapper.selectPage(page, wrapper);
    }

    /** 全部班次，{@code id ASC}；考勤组表单下拉。 */
    public List<AttendanceShift> listAllOrderedById() {
        return baseMapper.selectList(
                new LambdaQueryWrapper<AttendanceShift>().orderByAsc(AttendanceShift::getId));
    }

    /** 完整表单覆盖：午休用显式 set 写 NULL（updateById 空值策略会跳过 null）。 */
    public int updateFullForm(AttendanceShift shift) {
        return baseMapper.update(null, new LambdaUpdateWrapper<AttendanceShift>()
                .eq(AttendanceShift::getId, shift.getId())
                .set(AttendanceShift::getName, shift.getName())
                .set(AttendanceShift::getStartTime, shift.getStartTime())
                .set(AttendanceShift::getEndTime, shift.getEndTime())
                .set(AttendanceShift::getLunchStart, shift.getLunchStart())
                .set(AttendanceShift::getLunchEnd, shift.getLunchEnd())
                .set(AttendanceShift::getGraceMinutes, shift.getGraceMinutes())
                .set(AttendanceShift::getRemark, shift.getRemark())
                .set(AttendanceShift::getUpdateTime, new Date()));
    }
}
