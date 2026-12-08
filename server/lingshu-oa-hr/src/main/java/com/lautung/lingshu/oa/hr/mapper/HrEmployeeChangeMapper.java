package com.lautung.lingshu.oa.hr.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.hr.HrEmployeeChange;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrChangeQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrChangeVo;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 异动记录 Mapper（#376 骨架 + #379 台账读面，ADR 0071 §异动）：只追加，不更新、不删除。
 *
 * <p>台账数据范围落在<b>生效后的部门快照</b> {@code hr_employee_change.dept_id}（部门列）
 * 与员工账号快照 {@code user_id}（本人列）；空集 {@code 1 = 0}。手写 SQL 显式带存活过滤
 * （ADR 0050）。
 */
public interface HrEmployeeChangeMapper extends BaseMapper<HrEmployeeChange> {

    IPage<HrChangeVo> selectChangePage(Page<HrChangeVo> page,
                                       @Param("query") HrChangeQueryVo query,
                                       @Param("deptIds") List<Long> deptIds,
                                       @Param("scope") DataScope scope);
}
