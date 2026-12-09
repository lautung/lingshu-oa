package com.lautung.lingshu.oa.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.vo.kb.KbDeptRefVo;
import com.lautung.lingshu.oa.vo.kb.KbUserRefVo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

/**
 * 知识库域只读用户与部门小读 Mapper（#393，ADR 0081/0050）：不依赖 auth 模块，
 * 每条手写 SQL 显式带 {@code is_deleted = 0}。
 */
@Mapper
public interface KbUserDeptMapper extends BaseMapper<SysUser> {

    /** 用户当前部门 id；账号不存在或已删返回 {@code null}。 */
    Long selectDeptId(@Param("userId") Long userId);

    /** 判断用户是否存在且未删除。 */
    int countAliveUser(@Param("userId") Long userId);

    /** 判断部门是否存在且未删除。 */
    int countAliveDept(@Param("deptId") Long deptId);

    /** 批量查询存活用户展示名。 */
    List<KbUserRefVo> selectUserRefs(@Param("userIds") Collection<Long> userIds);

    /** 批量查询存活部门名称。 */
    List<KbDeptRefVo> selectDeptRefs(@Param("deptIds") Collection<Long> deptIds);

    /** 查询全部启用且未删除的用户（供空间/文档协作者选择器使用）。 */
    List<KbUserRefVo> selectEnabledUserRefs();

    /** 查询全部启用且未删除的部门（供空间/文档协作者选择器使用）。 */
    List<KbDeptRefVo> selectEnabledDeptRefs();
}
