package com.lautung.lingshu.oa.hr.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrChangeQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrChangeVo;

import java.util.List;

/**
 * 人事异动台账（#379，ADR 0071 §异动）：只读分页，无新增/编辑/删除。
 *
 * <p>数据范围落 {@code hr_employee_change.dept_id}（生效后部门快照）与 {@code user_id}
 * （员工账号快照）。
 */
public interface HrChangeService {

    IPage<HrChangeVo> page(Page<HrChangeVo> page, HrChangeQueryVo query,
                           List<Long> deptSubtreeIds, DataScope scope);
}
