package com.lautung.lingshu.oa.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.vo.schedule.ScheduleUserRefVo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

/**
 * 日程域的用户/部门小读 Mapper（#388，ADR 0080 §6）：只读 {@code sys_user} 的存活行。
 *
 * <p>schedule 不依赖 auth（ADR 0080 的模块边），姓名/部门展示自建只读查询，
 * 每条手写 SQL 显式带 {@code is_deleted = 0}（ADR 0050 的存活过滤纪律）。
 */
@Mapper
public interface ScheduleUserMapper extends BaseMapper<SysUser> {

    /** 用户当前部门 id；账号不存在或已删返回 {@code null}。 */
    Long selectDeptId(@Param("userId") Long userId);

    /** 按 id 批量取展示名（姓名缺失回退用户名）；只返回存活账号。 */
    List<ScheduleUserRefVo> selectUserRefs(@Param("userIds") Collection<Long> userIds);

    /**
     * 启用账号的展示名（#390 同事下拉：办事「我的日程」邀请与忙闲都要选人）。
     *
     * <p>不能复用 {@code /admin/system/sysDept/userOptions}——那个端点挂部门页授予，
     * 办事用户没有后台菜单。这里只读存活且启用的账号，登录即有。
     */
    List<ScheduleUserRefVo> selectEnabledUserRefs();
}
