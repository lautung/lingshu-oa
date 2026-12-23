package com.lautung.lingshu.oa.attendance.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.attendance.mapper.AttendanceGroupMapper;
import com.lautung.lingshu.oa.model.attendance.AttendanceGroup;
import com.lautung.lingshu.oa.vo.attendance.AttendanceGroupVo;
import org.springframework.stereotype.Repository;

/**
 * 考勤组持久化入口（#450，ADR 0086）：分页行 join 班次名称与成员数、绑定班次计数
 * 收在这里，service/controller 不再直接访问 Mapper。
 */
@Repository
public class AttendanceGroupRepository extends CrudRepository<AttendanceGroupMapper, AttendanceGroup> {

    /** 考勤组分页：join 班次名称与成员数，可选名称包含匹配，{@code id DESC}。 */
    public IPage<AttendanceGroupVo> pageGroups(Page<AttendanceGroupVo> page, String name) {
        return baseMapper.selectGroupPage(page, name);
    }

    /** 绑定给定班次的考勤组数量（软删行不算）。 */
    public long countByShiftId(Long shiftId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<AttendanceGroup>()
                .eq(AttendanceGroup::getShiftId, shiftId));
        return count == null ? 0L : count;
    }
}
