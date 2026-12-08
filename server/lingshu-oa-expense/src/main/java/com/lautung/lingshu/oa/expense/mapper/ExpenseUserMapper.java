package com.lautung.lingshu.oa.expense.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.system.SysUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 报销域的用户小读 Mapper（#384，ADR 0072）：只读 {@code sys_user} 的存活行，取申请人
 * 当前部门用于提交快照与「无部门拒绝」；不依赖 auth 模块（跨表小读例外，ADR 0050 同族）。
 */
@Mapper
public interface ExpenseUserMapper extends BaseMapper<SysUser> {

    /** 申请人当前部门 id；账号不存在或已删返回 {@code null}。 */
    Long selectDeptId(@Param("userId") Long userId);
}
