package com.lautung.lingshu.oa.hr.archive;

import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePort;
import com.lautung.lingshu.oa.hr.mapper.HrEmployeeMapper;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Component;

/**
 * {@link EmployeeArchivePort} 的 hr 实现（#376，ADR 0071）：只查未删除的 {@code hr_employee} 行。
 *
 * <p>auth 只在删除保护与用户页只读上问这三题；具体语义是「是否有未删除档案」
 * 「该部门/岗位是否被任一未删除档案当前任职引用」，与 ADR 的删除保护口径一致。
 */
@Component
public class HrEmployeeArchivePort implements EmployeeArchivePort {

    private final HrEmployeeMapper employeeMapper;

    public HrEmployeeArchivePort(HrEmployeeMapper employeeMapper) {
        this.employeeMapper = employeeMapper;
    }

    @Override
    public boolean hasArchive(Long userId) {
        if (userId == null) {
            return false;
        }
        return employeeMapper.selectCount(new LambdaQueryWrapper<HrEmployee>()
                .eq(HrEmployee::getUserId, userId)) > 0;
    }

    @Override
    public boolean isDeptReferenced(Long deptId) {
        if (deptId == null) {
            return false;
        }
        return employeeMapper.selectCount(new LambdaQueryWrapper<HrEmployee>()
                .eq(HrEmployee::getDeptId, deptId)) > 0;
    }

    @Override
    public boolean isPostReferenced(Long postId) {
        if (postId == null) {
            return false;
        }
        return employeeMapper.selectCount(new LambdaQueryWrapper<HrEmployee>()
                .eq(HrEmployee::getPostId, postId)) > 0;
    }
}
