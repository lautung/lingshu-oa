package com.lautung.lingshu.oa.hr.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.hr.HrEmployee;

/**
 * 员工档案 Mapper（#376，ADR 0071）。引用计数走 BaseMapper 的查询条件，
 * 不手写 SQL（存活过滤由 {@code @TableLogic} 负责）。
 */
public interface HrEmployeeMapper extends BaseMapper<HrEmployee> {
}
