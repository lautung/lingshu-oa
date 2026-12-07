package com.lautung.lingshu.oa.hr.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.hr.HrEmployeeChange;

/** 异动记录 Mapper（#376，ADR 0071）：只追加，不更新、不删除。 */
public interface HrEmployeeChangeMapper extends BaseMapper<HrEmployeeChange> {
}
