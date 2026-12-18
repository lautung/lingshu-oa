package com.lautung.lingshu.oa.attendance.repository;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.attendance.mapper.AttendanceStatMapper;
import com.lautung.lingshu.oa.model.attendance.AttendancePunch;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.attendance.AttendanceStatVo;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;

/**
 * 月度统计行集合持久化入口（#450，ADR 0086）：只读跨表聚合查询原样透传
 * {@link AttendanceStatMapper} 的 XML，行集合与五档数据范围语义不变。
 */
@Repository
public class AttendanceStatRepository extends CrudRepository<AttendanceStatMapper, AttendancePunch> {

    /** 月度统计行集合分页（组内启用账号 ∪ 当月有流水账号，五档数据范围）。 */
    public IPage<AttendanceStatVo> pageStats(Page<AttendanceStatVo> page,
                                             LocalDate beginDate,
                                             LocalDate endDate,
                                             DataScope scope) {
        return baseMapper.selectStatPage(page, beginDate, endDate, scope);
    }

    /** 下钻可见性校验：同一行集合 + 同一数据范围，按 userId 精确查一行。 */
    public AttendanceStatVo findScopedStatUser(LocalDate beginDate,
                                               LocalDate endDate,
                                               Long userId,
                                               DataScope scope) {
        return baseMapper.selectScopedStatUser(beginDate, endDate, userId, scope);
    }
}
