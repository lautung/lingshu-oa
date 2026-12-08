package com.lautung.lingshu.oa.expense.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 报销域的用户小读 Mapper（#384，ADR 0072）：只读 {@code sys_user} 的存活行，取申请人
 * 当前部门用于提交快照与「无部门拒绝」；不依赖 auth 模块（跨表小读例外，ADR 0050 同族）。
 */
@Mapper
public interface ExpenseUserMapper extends BaseMapper<SysUser> {

    /** 申请人当前部门 id；账号不存在、已删，或部门已删/停用时返回 {@code null}。 */
    Long selectDeptId(@Param("userId") Long userId);

    /** 申请人展示名（姓名缺失回退用户名）；账号不存在或已删返回 {@code null}。 */
    String selectDisplayName(@Param("userId") Long userId);

    /** 部门名；部门不存在或已删返回 {@code null}。 */
    String selectDeptName(@Param("deptId") Long deptId);

    /** 启用且未删的部门（扁平，按 sort_value、id 排序）：台账/统计的部门筛选下拉。 */
    List<SysDept> selectEnabledDepts();
}
