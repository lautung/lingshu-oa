package com.lautung.lingshu.oa.schedule.repository;

import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.schedule.mapper.ScheduleUserMapper;
import com.lautung.lingshu.oa.vo.schedule.ScheduleUserRefVo;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 日程域的用户/部门只读入口（#453，ADR 0086）：跨表小读只暴露语义方法，
 * 普通单行读可走 {@code CrudRepository} 继承的无 Wrapper 方法。
 */
@Repository
public class ScheduleUserRepository extends CrudRepository<ScheduleUserMapper, SysUser> {

    /** 用户当前部门 id；账号不存在/已删/无部门返回空。 */
    public Optional<Long> findDeptId(Long userId) {
        return Optional.ofNullable(baseMapper.selectDeptId(userId));
    }

    /** 按 id 批量取展示名（姓名缺失回退用户名）；只返回存活账号。 */
    public List<ScheduleUserRefVo> listUserRefs(Collection<Long> userIds) {
        return baseMapper.selectUserRefs(userIds);
    }

    /** 启用账号的展示名，按 id 升序。 */
    public List<ScheduleUserRefVo> listEnabledUserRefs() {
        return baseMapper.selectEnabledUserRefs();
    }
}
