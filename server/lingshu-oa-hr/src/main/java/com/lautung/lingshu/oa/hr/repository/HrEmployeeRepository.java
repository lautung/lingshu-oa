package com.lautung.lingshu.oa.hr.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.hr.mapper.HrEmployeeMapper;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeAccountVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeStatsVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeVo;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 员工档案持久化入口（#451，ADR 0086）：范围查询、详情、统计、锁读、判存与档案写动作
 * 收在这里，service 不再构造 Wrapper。手写 XML 的范围与存活过滤口径保持原样。
 */
@Repository
public class HrEmployeeRepository extends CrudRepository<HrEmployeeMapper, HrEmployee> {

    /** 管理页分页：五档数据范围、关键字/部门/状态/合同到期筛选都落在 XML。 */
    public IPage<HrEmployeeVo> page(Page<HrEmployeeVo> page, HrEmployeeQueryVo query,
                                    List<Long> deptIds, DataScope scope,
                                    LocalDate today, LocalDate expiringUntil) {
        return baseMapper.selectEmployeePage(page, query, deptIds, scope, today, expiringUntil);
    }

    /** 带五档数据范围的详情；范围外或不存在返回 null。 */
    public HrEmployeeVo findScopedDetail(Long id, DataScope scope,
                                         LocalDate today, LocalDate expiringUntil) {
        return baseMapper.selectEmployeeDetail(id, scope, today, expiringUntil);
    }

    /** 员工统计卡四项标量。 */
    public HrEmployeeStatsVo stats(DataScope scope, LocalDate today, LocalDate expiringUntil) {
        return baseMapper.selectEmployeeStats(scope, today, expiringUntil);
    }

    /** 直属上级候选：只列在职档案，按数据范围收口。 */
    public List<HrEmployeeVo> leaderOptions(Long excludeId, DataScope scope) {
        return baseMapper.selectLeaderOptions(excludeId, scope);
    }

    /** 可绑定账号：启用、在范围内、未被其他未删除档案占用。 */
    public List<HrEmployeeAccountVo> bindableAccounts(Long employeeId, DataScope scope) {
        return baseMapper.selectBindableAccounts(employeeId, scope);
    }

    /** 已用的最大工号（含软删行；XML 注解 SQL 语义不变）。 */
    public String maxEmployeeNo() {
        return baseMapper.selectMaxEmployeeNo();
    }

    /** 行锁读存活档案，串行化同一员工的并发提交与审批终态回写。 */
    public HrEmployee findByIdForUpdate(Long id) {
        return baseMapper.selectByIdForUpdate(id);
    }

    /** 录入错误删除前释放身份证唯一索引（与用户删名同一做法）。 */
    public int releaseIdCard(Long id) {
        return baseMapper.releaseIdCard(id);
    }

    /** 是否有未删除档案绑定该账号。 */
    public boolean existsByUserId(Long userId) {
        return exists(new LambdaQueryWrapper<HrEmployee>().eq(HrEmployee::getUserId, userId));
    }

    /** 批量查询已绑定未删除档案的账号 id 集合（#474）：消除批量删用户时的逐 user 查库。 */
    public Set<Long> findArchivedUserIds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Set.of();
        }
        List<Long> distinct = userIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return Set.of();
        }
        return baseMapper.selectList(new LambdaQueryWrapper<HrEmployee>()
                        .select(HrEmployee::getUserId)
                        .in(HrEmployee::getUserId, distinct))
                .stream()
                .map(HrEmployee::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /** 是否有未删除档案当前任职于该部门。 */
    public boolean existsByDeptId(Long deptId) {
        return exists(new LambdaQueryWrapper<HrEmployee>().eq(HrEmployee::getDeptId, deptId));
    }

    /** 是否有未删除档案当前任职于该岗位。 */
    public boolean existsByPostId(Long postId) {
        return exists(new LambdaQueryWrapper<HrEmployee>().eq(HrEmployee::getPostId, postId));
    }

    /** 身份证号是否已被其他未删除档案占用（编辑时排除自身）。 */
    public boolean existsByIdCardExcluding(String idCard, Long excludeId) {
        return exists(new LambdaQueryWrapper<HrEmployee>()
                .eq(HrEmployee::getIdCard, idCard)
                .ne(excludeId != null, HrEmployee::getId, excludeId));
    }

    /** 账号是否已被其他未删除档案绑定（编辑时排除自身）。 */
    public boolean existsByUserIdExcluding(Long userId, Long excludeId) {
        return exists(new LambdaQueryWrapper<HrEmployee>()
                .eq(HrEmployee::getUserId, userId)
                .ne(excludeId != null, HrEmployee::getId, excludeId));
    }

    /** 编辑档案：显式 set 覆盖可空字段；仅换绑账号时更新 user_id；update_time 由公共字段 handler 填。 */
    public int updateProfile(Long id, ProfileUpdate update) {
        LambdaUpdateWrapper<HrEmployee> profile = new LambdaUpdateWrapper<>();
        profile.eq(HrEmployee::getId, id)
                .set(HrEmployee::getName, update.name())
                .set(HrEmployee::getPhone, update.phone())
                .set(HrEmployee::getGender, update.gender())
                .set(HrEmployee::getBirthday, update.birthday())
                .set(HrEmployee::getIdCard, update.idCard())
                .set(HrEmployee::getEmergencyContactName, update.emergencyContactName())
                .set(HrEmployee::getEmergencyContactPhone, update.emergencyContactPhone())
                .set(HrEmployee::getDeptId, update.deptId())
                .set(HrEmployee::getPostId, update.postId())
                .set(HrEmployee::getLeaderId, update.leaderId())
                .set(HrEmployee::getHireDate, update.hireDate())
                .set(HrEmployee::getRemark, update.remark());
        if (update.updateUserId()) {
            profile.set(HrEmployee::getUserId, update.userId());
        }
        return baseMapper.update(new HrEmployee(), profile);
    }

    /**
     * 档案编辑的字段包（含是否换绑账号标志）：逐列显式 set，允许把可空列置空。
     */
    public record ProfileUpdate(
            String name,
            String phone,
            Integer gender,
            LocalDate birthday,
            String idCard,
            String emergencyContactName,
            String emergencyContactPhone,
            Long deptId,
            Long postId,
            Long leaderId,
            LocalDate hireDate,
            String remark,
            Long userId,
            boolean updateUserId) {
    }

    /**
     * 再入职：仅离职档案可改（状态 CAS），回填入职信息、置在职并显式把 leave_date 置空；
     * update_time 由公共字段 handler 填（ADR 0031）。
     */
    public int markRehired(Long id, LocalDate hireDate, Long deptId, Long postId, Long leaderId,
                           String remark) {
        LambdaUpdateWrapper<HrEmployee> update = new LambdaUpdateWrapper<>();
        update.eq(HrEmployee::getId, id)
                .eq(HrEmployee::getStatus, HrEmployee.STATUS_RESIGNED)
                .set(HrEmployee::getHireDate, hireDate)
                .set(HrEmployee::getDeptId, deptId)
                .set(HrEmployee::getPostId, postId)
                .set(HrEmployee::getLeaderId, leaderId)
                .set(HrEmployee::getRemark, remark)
                .set(HrEmployee::getStatus, HrEmployee.STATUS_ACTIVE)
                .set(HrEmployee::getLeaveDate, null);
        return baseMapper.update(new HrEmployee(), update);
    }

    /** 离职单终态通过：档案置离职并落 leave_date。 */
    public int markResigned(Long id, LocalDate leaveDate, Date updateTime) {
        LambdaUpdateWrapper<HrEmployee> update = new LambdaUpdateWrapper<>();
        update.eq(HrEmployee::getId, id)
                .set(HrEmployee::getStatus, HrEmployee.STATUS_RESIGNED)
                .set(HrEmployee::getLeaveDate, leaveDate)
                .set(HrEmployee::getUpdateTime, updateTime);
        return baseMapper.update(null, update);
    }

    /** 调岗单终态通过：档案部门/岗位改为目标值。 */
    public int updateOrganization(Long id, Long deptId, Long postId, Date updateTime) {
        LambdaUpdateWrapper<HrEmployee> update = new LambdaUpdateWrapper<>();
        update.eq(HrEmployee::getId, id)
                .set(HrEmployee::getDeptId, deptId)
                .set(HrEmployee::getPostId, postId)
                .set(HrEmployee::getUpdateTime, updateTime);
        return baseMapper.update(null, update);
    }

    private boolean exists(LambdaQueryWrapper<HrEmployee> query) {
        Long count = baseMapper.selectCount(query);
        return count != null && count > 0;
    }
}
