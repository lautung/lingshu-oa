package com.lautung.lingshu.oa.kb.repository;

import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.kb.mapper.KbUserDeptMapper;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.vo.kb.KbDeptRefVo;
import com.lautung.lingshu.oa.vo.kb.KbUserRefVo;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 知识库域只读用户与部门持久化入口（#454，ADR 0086）：只暴露本域跨表语义读方法，
 * 每条 XML 查询显式带 {@code is_deleted = 0}。
 */
@Repository
public class KbUserDeptRepository extends CrudRepository<KbUserDeptMapper, SysUser> {

    /** 用户当前部门 id；账号不存在或已删返回空。 */
    public Optional<Long> findDeptId(Long userId) {
        return Optional.ofNullable(baseMapper.selectDeptId(userId));
    }

    /** 用户是否存在且未删除。 */
    public boolean existsAliveUser(Long userId) {
        return baseMapper.countAliveUser(userId) > 0;
    }

    /** 部门是否存在且未删除。 */
    public boolean existsAliveDept(Long deptId) {
        return baseMapper.countAliveDept(deptId) > 0;
    }

    /** 批量查询存活用户展示名。 */
    public List<KbUserRefVo> listUserRefs(Collection<Long> userIds) {
        return baseMapper.selectUserRefs(userIds);
    }

    /** 批量查询存活部门名称。 */
    public List<KbDeptRefVo> listDeptRefs(Collection<Long> deptIds) {
        return baseMapper.selectDeptRefs(deptIds);
    }

    /** 查询全部启用且未删除的用户（供空间/文档协作者选择器使用）。 */
    public List<KbUserRefVo> listEnabledUserRefs() {
        return baseMapper.selectEnabledUserRefs();
    }

    /** 查询全部启用且未删除的部门（供空间/文档协作者选择器使用）。 */
    public List<KbDeptRefVo> listEnabledDeptRefs() {
        return baseMapper.selectEnabledDeptRefs();
    }
}
