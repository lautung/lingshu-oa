package com.lautung.lingshu.oa.hr.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.hr.mapper.HrEmployeeChangeMapper;
import com.lautung.lingshu.oa.model.hr.HrEmployeeChange;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrChangeQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrChangeVo;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 人事异动台账持久化入口（#451，ADR 0086）：只读分页与删除保护判存收在这里；
 * 台账只追加（写入走继承的 {@code save}），不更新、不删除。
 */
@Repository
public class HrEmployeeChangeRepository extends CrudRepository<HrEmployeeChangeMapper, HrEmployeeChange> {

    /** 异动台账分页：五档数据范围与类型/日期/关键字筛选落在 XML。 */
    public IPage<HrChangeVo> page(Page<HrChangeVo> page, HrChangeQueryVo query,
                                  List<Long> deptIds, DataScope scope) {
        return baseMapper.selectChangePage(page, query, deptIds, scope);
    }

    /** 该员工是否存在入职之外的人事异动（删除保护用）。 */
    public boolean existsNonEntryByEmployeeId(Long employeeId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<HrEmployeeChange>()
                .eq(HrEmployeeChange::getEmployeeId, employeeId)
                .ne(HrEmployeeChange::getChangeType, HrEmployeeChange.TYPE_ENTRY));
        return count != null && count > 0;
    }
}
