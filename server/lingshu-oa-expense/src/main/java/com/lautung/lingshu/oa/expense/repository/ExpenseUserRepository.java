package com.lautung.lingshu.oa.expense.repository;

import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.expense.mapper.ExpenseUserMapper;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Optional;

/**
 * 报销域用户/部门只读入口（#452，ADR 0086）：跨表小读（显式存活过滤）收在这里；
 * 申请人实体快照走继承的 {@code getById}。
 */
@Repository
public class ExpenseUserRepository extends CrudRepository<ExpenseUserMapper, SysUser> {

    /** 申请人当前部门 id；账号不存在、已删，或部门已删/停用时返回 {@code null}。 */
    public Long findDeptId(Long userId) {
        return baseMapper.selectDeptId(userId);
    }

    /** 申请人展示名（姓名缺失回退用户名）；账号不存在、已删或值为空返回空。 */
    public Optional<String> findDisplayName(Long userId) {
        return Optional.ofNullable(baseMapper.selectDisplayName(userId))
                .filter(StringUtils::hasText);
    }

    /** 部门名；部门不存在、已删或值为空返回空。 */
    public Optional<String> findDeptName(Long deptId) {
        return Optional.ofNullable(baseMapper.selectDeptName(deptId))
                .filter(StringUtils::hasText);
    }

    /** 启用且未删的部门（按 sort_value、id 排序）：台账/统计的部门筛选下拉。 */
    public List<SysDept> listEnabledDepts() {
        return baseMapper.selectEnabledDepts();
    }
}
