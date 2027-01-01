package com.lautung.lingshu.oa.auth.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.auth.mapper.SysUserMapper;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.security.session.UserSessionStateProvider;
import com.lautung.lingshu.oa.vo.system.SysUserQueryVo;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.io.Serializable;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 用户持久化入口（#455，ADR 0086）：列表/导出/角色成员分页、用户名判重、让位于软删与
 * 档案同步/离职停用等写动作收在这里，service 不再构造 Wrapper。注解 SQL
 * {@code changePassword}/{@code bumpTokenVersion} 原样保留。
 */
@Repository
public class SysUserRepository extends CrudRepository<SysUserMapper, SysUser> {

    /** 按用户名查用户（登录/演示种子）；大小写不敏感（旧 MySQL 排序规则口径，#639 review）。 */
    public SysUser findByUsername(String username) {
        return baseMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .apply("LOWER(username) = LOWER({0})", username));
    }

    /** 查询未软删用户的会话核验状态（status + token_version）；不存在或已删返回 empty。 */
    public Optional<UserSessionStateProvider.UserSessionState> findSessionState(Long userId) {
        if (userId == null) {
            return Optional.empty();
        }
        SysUser user = baseMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .select(SysUser::getStatus, SysUser::getTokenVersion)
                .eq(SysUser::getId, userId));
        if (user == null) {
            return Optional.empty();
        }
        int status = user.getStatus() == null ? 0 : user.getStatus();
        return Optional.of(new UserSessionStateProvider.UserSessionState(status, user.tokenVersionOrDefault()));
    }

    /** 按用户名批量读未删除用户（#468）：待处理名单显示名按批解析，避免逐 username 查库。 */
    public List<SysUser> listByUsernames(Collection<String> usernames) {
        if (usernames == null || usernames.isEmpty()) {
            return List.of();
        }
        List<String> distinct = usernames.stream()
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return List.of();
        }
        StringBuilder placeholders = new StringBuilder();
        for (int i = 0; i < distinct.size(); i++) {
            if (i > 0) {
                placeholders.append(',');
            }
            placeholders.append("LOWER({").append(i).append("})");
        }
        // 用户名比较大小写不敏感（旧 MySQL 排序规则口径，#639 review）。
        return baseMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .apply("LOWER(username) IN (" + placeholders + ")", distinct.toArray()));
    }

    /** 用户名是否已存在（大小写不敏感，#639 review）；编辑时排除自身行。 */
    public boolean existsByUsernameExcluding(String username, Long excludeId) {
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<SysUser>()
                .apply("LOWER(username) = LOWER({0})", username);
        if (excludeId != null) {
            wrapper.ne(SysUser::getId, excludeId);
        }
        Long count = baseMapper.selectCount(wrapper);
        return count != null && count > 0;
    }

    /** 改密并在同一条 UPDATE 里递增 token_version。 */
    public int changePassword(Long id, String password) {
        return baseMapper.changePassword(id, password);
    }

    /** 历史 MD5 密码透明升级为 BCrypt：只写 password 列，不递增 token_version（存储格式升级不是改密）。 */
    public int upgradePassword(Long id, String encodedPassword) {
        LambdaUpdateWrapper<SysUser> update = new LambdaUpdateWrapper<>();
        update.eq(SysUser::getId, id)
                .set(SysUser::getPassword, encodedPassword);
        return baseMapper.update(new SysUser(), update);
    }

    /** 只递增 token_version（离职停用作废旧凭证）。 */
    public int bumpTokenVersion(Long id) {
        return baseMapper.bumpTokenVersion(id);
    }

    /** 删除让位：同事务把 username 置空释放唯一索引。 */
    public int releaseUsername(Serializable id) {
        LambdaUpdateWrapper<SysUser> free = new LambdaUpdateWrapper<>();
        free.eq(SysUser::getId, id).set(SysUser::getUsername, null);
        return baseMapper.update(null, free);
    }

    /** 批量删除让位：同事务把一批用户的 username 置空。 */
    public int releaseUsernames(Collection<?> ids) {
        LambdaUpdateWrapper<SysUser> free = new LambdaUpdateWrapper<>();
        free.in(SysUser::getId, ids).set(SysUser::getUsername, null);
        return baseMapper.update(null, free);
    }

    /** 档案同步：覆盖 dept_id 并刷新 update_time，只写这两列。 */
    public int updateOrganization(Long userId, Long deptId, Date updateTime) {
        LambdaUpdateWrapper<SysUser> update = new LambdaUpdateWrapper<>();
        update.eq(SysUser::getId, userId)
                .set(SysUser::getDeptId, deptId)
                .set(SysUser::getUpdateTime, updateTime);
        return baseMapper.update(null, update);
    }

    /** 离职停用：status=0 并刷新 update_time。 */
    public int deactivate(Long userId, Date updateTime) {
        LambdaUpdateWrapper<SysUser> update = new LambdaUpdateWrapper<>();
        update.eq(SysUser::getId, userId)
                .set(SysUser::getStatus, 0)
                .set(SysUser::getUpdateTime, updateTime);
        return baseMapper.update(null, update);
    }

    /** 列级状态更新（#474）：只写 status 列与公共字段 update_time，不触碰密码/口令版本/资料列。 */
    public int updateStatus(Long id, Integer status) {
        LambdaUpdateWrapper<SysUser> update = new LambdaUpdateWrapper<>();
        update.eq(SysUser::getId, id)
                .set(SysUser::getStatus, status);
        return baseMapper.update(new SysUser(), update);
    }

    /** 部门下的未删除用户数（部门删除保护）。 */
    public long countByDeptId(Long deptId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getDeptId, deptId));
        return count == null ? 0L : count;
    }

    /** 部门负责人选择器：启用用户按用户名、id 升序。 */
    public List<SysUser> findEnabledOrderedByUsername() {
        return list(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getStatus, 1)
                .orderByAsc(SysUser::getUsername)
                .orderByAsc(SysUser::getId));
    }

    /** 按 id 读数据范围内的未删除用户：与列表共用 {@link #applyDataScope}，范围外返回 empty。 */
    public Optional<SysUser> findByIdInScope(Long id, DataScope scope) {
        if (id == null || scope == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(baseMapper.selectOne(buildScopedIdQuery(id, scope)));
    }

    /**
     * 数据范围内用户行锁读（{@code FOR UPDATE}）：并发整体替换用户角色时按用户串行化。
     * 调用方须保证它是事务内第一条 DB 查询（PostgreSQL READ COMMITTED 下后续查询才会读最新已提交行）。
     */
    public Optional<SysUser> findByIdInScopeForUpdate(Long id, DataScope scope) {
        if (id == null || scope == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(baseMapper.selectOne(buildScopedIdQuery(id, scope).last("FOR UPDATE")));
    }

    /**
     * 角色成员整体替换的首条锁定读：按 id 升序锁受影响用户（请求用户 ∪ 角色当前活跃成员）。
     * 调用方随后按同一全局锁序锁 sys_role 再写关系行（#639 review）。
     */
    public List<Long> lockAffectedUserIdsForRoleReplacement(Long roleId, Collection<Long> requestedUserIds) {
        if (roleId == null) {
            return List.of();
        }
        return baseMapper.lockAffectedUserIdsForRoleReplacement(roleId,
                requestedUserIds == null ? List.of() : requestedUserIds);
    }

    /**
     * 删除角色的首条锁定读：按 id 升序锁受影响用户（这些角色当前的活跃成员）。
     */
    public List<Long> lockMemberUserIdsForRoles(Collection<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return List.of();
        }
        return baseMapper.lockMemberUserIdsForRoles(roleIds);
    }

    LambdaQueryWrapper<SysUser> buildScopedIdQuery(Long id, DataScope scope) {
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getId, id);
        if (scope == null) {
            wrapper.apply("1 = 0");
            return wrapper;
        }
        applyDataScope(wrapper, scope);
        return wrapper;
    }

    /** 用户列表/导出分页：条件、部门子树、DataScope 与排序只在 {@link #buildUserQuery} 组装一次。 */
    public IPage<SysUser> pageUsers(Page<SysUser> page, SysUserQueryVo query,
                                    List<Long> deptSubtreeIds, DataScope scope, boolean ordered) {
        return baseMapper.selectPage(page, buildUserQuery(query, deptSubtreeIds, scope, ordered));
    }

    /**
     * 用户列表与导出共用的查询条件（#259）：关键字、时间范围、状态、部门子树与 DataScope
     * 只在这里组装一次，防止「列表能看到的行」和「导出的行」各写一套而悄悄分叉。
     *
     * <p>部门子树由调用方用 {@code SysDeptService#findSubtreeIds} 解析后传入；空列表表示
     * 选中部门不存在/已删，得到零行。数据范围按 ADR 0057：部门集 {@code in} 与本人行
     * {@code eq} 并集，两者都空时是 {@code 1 = 0} 而不是整表。
     */
    LambdaQueryWrapper<SysUser> buildUserQuery(
            SysUserQueryVo query, List<Long> deptSubtreeIds, DataScope scope, boolean ordered) {
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(query.getKeyword())) {
            wrapper.apply("LOWER(username) LIKE LOWER(CONCAT('%', {0}, '%'))", query.getKeyword());
        }
        // main 既有的时间范围过滤不在客户端使用，但属于公开 API 面，保留语义（#260 回归修复）；
        // 绑定 JDBC Timestamp 以兼容 PostgreSQL（#639/#647）。
        if (query.getCreateTimeBeginTimestamp() != null) {
            wrapper.ge(SysUser::getCreateTime, query.getCreateTimeBeginTimestamp());
        }
        if (query.getCreateTimeEndTimestamp() != null) {
            wrapper.le(SysUser::getCreateTime, query.getCreateTimeEndTimestamp());
        }
        if (query.getStatus() != null) {
            wrapper.eq(SysUser::getStatus, query.getStatus());
        }
        if (query.getDeptId() != null) {
            // 只是额外的 AND，不放宽数据范围；子树空即零行。
            if (deptSubtreeIds == null || deptSubtreeIds.isEmpty()) {
                wrapper.apply("1 = 0");
            } else {
                wrapper.in(SysUser::getDeptId, deptSubtreeIds);
            }
        }
        applyDataScope(wrapper, scope);
        if (ordered) {
            wrapper.orderByAsc(SysUser::getId);
        }
        return wrapper;
    }

    /** 角色侧成员分页（#256）：关键字匹配用户名/姓名/手机号，assigned 过滤，按 id 升序。 */
    public IPage<SysUser> pageRoleMembers(Page<SysUser> page, Set<Long> memberIds,
                                          String keyword, Boolean assigned) {
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            // 角色成员自己的关键字口径：用户名 / 姓名 / 手机号任一命中；用户页只 like username，不复用该口径。
            wrapper.and(nested -> nested
                    .apply("LOWER(username) LIKE LOWER(CONCAT('%', {0}, '%'))", trimmed)
                    .or().apply("LOWER(name) LIKE LOWER(CONCAT('%', {0}, '%'))", trimmed)
                    .or().apply("LOWER(phone) LIKE LOWER(CONCAT('%', {0}, '%'))", trimmed));
        }
        // 角色是全局配置：成员列表不套数据范围（ADR 0056 的例外由本端点自己声明）。
        if (Boolean.TRUE.equals(assigned)) {
            if (memberIds.isEmpty()) {
                wrapper.apply("1 = 0");
            } else {
                wrapper.in(SysUser::getId, memberIds);
            }
        } else if (Boolean.FALSE.equals(assigned) && !memberIds.isEmpty()) {
            wrapper.notIn(SysUser::getId, memberIds);
        }
        // 稳定排序（ADR 0045）：分页翻页不因同值行漂移。
        wrapper.orderByAsc(SysUser::getId);
        return baseMapper.selectPage(page, wrapper);
    }

    private static void applyDataScope(LambdaQueryWrapper<SysUser> wrapper, DataScope scope) {
        if (scope == null || scope.isUnrestricted()) {
            return;
        }
        Set<Long> deptIds = scope.getDeptIds();
        Long selfUserId = scope.getSelfUserId();
        if (deptIds.isEmpty() && selfUserId == null) {
            wrapper.apply("1 = 0");
            return;
        }
        wrapper.and(nested -> {
            if (!deptIds.isEmpty()) {
                nested.in(SysUser::getDeptId, deptIds);
            }
            if (selfUserId != null) {
                if (!deptIds.isEmpty()) {
                    nested.or();
                }
                nested.eq(SysUser::getId, selfUserId);
            }
        });
    }
}
