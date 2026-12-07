package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePort;
import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePorts;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.auth.mapper.SysDeptMapper;
import com.lautung.lingshu.oa.auth.mapper.SysUserMapper;
import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.auth.service.SysUserPostService;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.security.custom.AccountStatus;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.vo.system.SysUserDetailVo;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.Serializable;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * <p>
 * 用户表 服务实现类
 * </p>
 *
 * @since 2023-02-02
 */
@Service
public class SysUserServiceImpl extends ServiceImpl<SysUserMapper, SysUser> implements SysUserService {

    @Autowired
    private SysPostService sysPostService;

    @Autowired
    private SysUserPostService sysUserPostService;

    @Autowired
    private SysDeptMapper sysDeptMapper;

    @Autowired(required = false)
    private TokenSessionService tokenSessionService;

    /**
     * 人事档案只读端口（#376，ADR 0071）：hr 未装配时按无档案处理。
     * 用 {@link ObjectProvider} 而不是直接注入，避免 auth 对 hr 的 bean 注册顺序产生依赖。
     */
    @Autowired(required = false)
    private ObjectProvider<EmployeeArchivePort> employeeArchivePort;

    private EmployeeArchivePort archivePort() {
        return EmployeeArchivePorts.resolve(employeeArchivePort);
    }

    //更新状态
    @Override
    public void updateStatus(Long id, Integer status) {
        //根据userid查询用户对象
        SysUser sysUser = baseMapper.selectById(id);
        if (sysUser == null) {
            return;
        }
        //设置修改状态值
        sysUser.setStatus(status);
        //调用方法进行修改
        baseMapper.updateById(sysUser);
        if (tokenSessionService != null && status != null) {
            if (!AccountStatus.isEnabled(status)) {
                runAfterCommit(() -> tokenSessionService.disableUser(id));
            } else {
                runAfterCommit(() -> {
                    // 重新启用前先清掉停用前签发的全部 Access/Refresh 令牌，防止旧凭证随解封复活。
                    tokenSessionService.invalidateAllForUser(id);
                    tokenSessionService.enableUser(id);
                });
            }
        }
    }

    //改密：写入新哈希并递增令牌版本，同时作废全部在线 Access/Refresh 令牌
    @Override
    public void changePassword(Long id, String encodedPassword) {
        baseMapper.changePassword(id, encodedPassword);
        if (tokenSessionService != null) {
            runAfterCommit(() -> tokenSessionService.invalidateAllForUser(id));
        }
    }

    //头像对象键只写 head_url 列，走实体更新让公共字段处理器刷新 update_time（ADR 0031）。
    @Override
    public boolean updateHeadUrl(Long id, String headUrl) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setHeadUrl(headUrl);
        return baseMapper.updateById(user) > 0;
    }

    //根据用户名进行查询
    @Override
    public SysUser getUserByUserName(String username) {
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SysUser::getUsername,username);
        SysUser sysUser = baseMapper.selectOne(wrapper);
        return sysUser;
    }

    //用户名唯一（ADR 0042）：查重先行给出命名拒绝，并发漏网由唯一索引兜底并翻译成同一文案。
    @Override
    public boolean save(SysUser user) {
        ensureUsernameAvailable(user.getUsername(), null);
        try {
            return super.save(user);
        } catch (DuplicateKeyException duplicate) {
            throw duplicateUsername();
        }
    }

    //username 为 null 即不改名（MyBatis-Plus 空值策略），不查重。
    @Override
    public boolean updateById(SysUser user) {
        if (user.getUsername() != null) {
            ensureUsernameAvailable(user.getUsername(), user.getId());
        }
        try {
            return super.updateById(user);
        } catch (DuplicateKeyException duplicate) {
            throw duplicateUsername();
        }
    }

    //删除让位（ADR 0042）：软删行对查询不可见但仍占唯一索引，同事务先置空用户名再软删，同时作废会话避免 2h Access Token 继续命中已删除用户。
    @Transactional
    @Override
    public boolean removeById(Serializable id) {
        rejectArchivedRemoval(List.of(id));
        LambdaUpdateWrapper<SysUser> free = new LambdaUpdateWrapper<>();
        free.eq(SysUser::getId, id).set(SysUser::getUsername, null);
        baseMapper.update(null, free);
        boolean removed = super.removeById(id);
        if (removed) {
            invalidateUsersAfterCommit(List.of(id));
        }
        return removed;
    }

    @Transactional
    @Override
    public boolean removeByIds(Collection<?> list) {
        if (list == null || list.isEmpty()) {
            return false;
        }
        List<?> ids = list.stream().filter(Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return false;
        }
        rejectArchivedRemoval(ids);
        LambdaUpdateWrapper<SysUser> free = new LambdaUpdateWrapper<>();
        free.in(SysUser::getId, ids).set(SysUser::getUsername, null);
        baseMapper.update(null, free);
        boolean removed = super.removeByIds(ids);
        if (removed) {
            invalidateUsersAfterCommit(ids);
        }
        return removed;
    }

    /**
     * 删除保护（#376，ADR 0071）：已绑定人事档案的账号不允许删除——账号删除会留下
     * 不可逆的档案断链，历史不可读；这类员工只能走离职。
     */
    private void rejectArchivedRemoval(Collection<?> ids) {
        EmployeeArchivePort port = archivePort();
        for (Object raw : ids) {
            Long userId = TokenSessionService.parseLoginId(raw);
            if (userId != null && port.hasArchive(userId)) {
                throw new BusinessException(201, "该用户已绑定人事档案，不允许删除，请先办理离职");
            }
        }
    }

    private void invalidateUsersAfterCommit(Collection<?> ids) {
        if (tokenSessionService == null || ids.isEmpty()) {
            return;
        }
        List<Long> userIds = ids.stream()
                .map(TokenSessionService::parseLoginId)
                .filter(Objects::nonNull)
                .toList();
        if (userIds.isEmpty()) {
            return;
        }
        runAfterCommit(() -> userIds.forEach(tokenSessionService::invalidateAllForUser));
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
            return;
        }
        action.run();
    }

    private void ensureUsernameAvailable(String username, Long excludeId) {
        if (username == null) {
            return;
        }
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SysUser::getUsername, username);
        if (excludeId != null) {
            wrapper.ne(SysUser::getId, excludeId);
        }
        if (baseMapper.selectCount(wrapper) > 0) {
            throw duplicateUsername();
        }
    }

    private static BusinessException duplicateUsername() {
        return new BusinessException(201, "用户名已存在");
    }

    @Override
    public Map<String, Object> getCurrentUser() {
        SysUser sysUser = baseMapper.selectById(LoginUserInfoHelper.getUserId());
        Map<String, Object> map = new HashMap<>();
        map.put("name", sysUser.getName());
        map.put("phone", sysUser.getPhone());
        return map;
    }

    /**
     * 建号与挂岗位同一事务（#248）：部门与岗位先校验，非法集合不留下半个用户；
     * postIds 缺省与空列表同义，都表示不挂岗位（ADR 0034 的 save 语义）。
     */
    @Transactional
    @Override
    public void saveUser(SysUser user, List<Long> postIds) {
        ensureDeptAssignable(user.getDeptId());
        List<Long> normalized = sysPostService.validateAssignablePostIds(postIds == null ? List.of() : postIds);
        if (!save(user)) {
            throw new BusinessException(201, "用户保存失败");
        }
        if (!normalized.isEmpty()) {
            sysUserPostService.replaceUserPosts(user.getId(), normalized);
        }
    }

    /**
     * 更新与岗位同步同一事务（#248）：postIds 未传保留、空列表清空、非空替换；
     * 显式 deptId 校验存在且启用（#249），非法集合不改用户行也不改关联行。
     * 改密与状态联动在事务提交后作废/同步 Redis 会话，避免回滚导致令牌误清。
     */
    @Transactional
    @Override
    public void updateUser(SysUser user, List<Long> postIds, String encodedPassword) {
        List<Long> normalized = postIds == null ? null : sysPostService.validateAssignablePostIds(postIds);
        SysUser existing = user.getId() == null ? null : baseMapper.selectById(user.getId());
        // 档案护栏先于部门存在性校验：有档案用户本就不许改归属，报错应指向真正原因（#376）。
        rejectArchivedOrganizationChange(existing, user, normalized);
        ensureDeptAssignable(user.getDeptId());
        if (!updateById(user)) {
            throw new BusinessException(201, "用户不存在");
        }
        if (normalized != null) {
            sysUserPostService.replaceUserPosts(user.getId(), normalized);
        }
        if (encodedPassword != null) {
            baseMapper.changePassword(user.getId(), encodedPassword);
        }
        if (tokenSessionService == null) {
            return;
        }
        Long targetId = user.getId();
        Integer requestedStatus = user.getStatus();
        boolean wasDisabled = existing != null && !AccountStatus.isEnabled(existing.getStatus());
        boolean passwordUpdated = encodedPassword != null;
        runAfterCommit(() -> {
            if (passwordUpdated) {
                tokenSessionService.invalidateAllForUser(targetId);
            }
            if (requestedStatus != null) {
                if (!AccountStatus.isEnabled(requestedStatus)) {
                    tokenSessionService.disableUser(targetId);
                } else if (wasDisabled || tokenSessionService.isDisabled(targetId)) {
                    tokenSessionService.invalidateAllForUser(targetId);
                    tokenSessionService.enableUser(targetId);
                }
            }
        });
    }

    /**
     * 有档案用户的组织归属只读（#376，ADR 0071）：{@code hr_employee.dept_id}/{@code post_id}
     * 是任职的唯一真相，用户页只允许改姓名/手机/状态/角色等；显式提交不同部门或不同岗位集合
     * 一律 201 命名拒绝（部门/岗位由档案保存或调岗单回写）。无档案账号维持现状。
     */
    private void rejectArchivedOrganizationChange(SysUser existing, SysUser requested, List<Long> normalizedPostIds) {
        if (existing == null || !archivePort().hasArchive(existing.getId())) {
            return;
        }
        boolean deptChanged = requested.getDeptId() != null
                && !Objects.equals(requested.getDeptId(), existing.getDeptId());
        boolean postsChanged = normalizedPostIds != null
                && !samePostIds(normalizedPostIds, sysUserPostService.findUserPostIds(existing.getId()));
        if (deptChanged || postsChanged) {
            throw new BusinessException(201, "该用户已绑定人事档案，部门与岗位由人事档案维护，不允许在此修改");
        }
    }

    private static boolean samePostIds(List<Long> left, List<Long> right) {
        return new HashSet<>(left).equals(new HashSet<>(right));
    }

    /**
     * 组织归属镜像（#376，ADR 0071）：档案保存/调岗通过后同事务覆盖账号部门并把
     * {@code sys_user_post} 整体替换为单值主岗位。只写这两列，不触碰姓名/手机/状态。
     */
    @Transactional
    @Override
    public void syncUserOrganizationFromArchive(Long userId, Long deptId, Long postId) {
        if (userId == null) {
            throw new BusinessException(201, "用户不存在");
        }
        LambdaUpdateWrapper<SysUser> update = new LambdaUpdateWrapper<>();
        update.eq(SysUser::getId, userId)
                .set(SysUser::getDeptId, deptId)
                .set(SysUser::getUpdateTime, new Date());
        if (baseMapper.update(null, update) <= 0) {
            throw new BusinessException(201, "用户不存在");
        }
        sysUserPostService.replaceUserPosts(userId, postId == null ? List.of() : List.of(postId));
    }

    /**
     * 离职停用（#376，ADR 0071）：{@code status=0} 并在同一条 UPDATE 里推进
     * {@code token_version}，让旧凭证永久作废（避免再入职启用后复活）；提交后置 Sa-Token
     * 停用态（监控仍能看到会话，下次核验失败），不删在线会话、不强退。
     */
    @Transactional
    @Override
    public void deactivateUserOnResign(Long userId) {
        if (userId == null) {
            throw new BusinessException(201, "用户不存在");
        }
        if (baseMapper.bumpTokenVersion(userId) <= 0) {
            throw new BusinessException(201, "用户不存在");
        }
        LambdaUpdateWrapper<SysUser> update = new LambdaUpdateWrapper<>();
        update.eq(SysUser::getId, userId)
                .set(SysUser::getStatus, 0)
                .set(SysUser::getUpdateTime, new Date());
        baseMapper.update(null, update);
        if (tokenSessionService != null) {
            runAfterCommit(() -> tokenSessionService.disableUser(userId));
        }
    }

    @Override
    public void banUser(Long id, long seconds) {
        if (seconds <= 0) {
            throw new BusinessException(201, "封禁时长必须大于 0 秒");
        }
        if (Objects.equals(id, LoginUserInfoHelper.getUserId())) {
            throw new BusinessException(201, "不能封禁当前登录用户");
        }
        if (id == null || baseMapper.selectById(id) == null) {
            throw new BusinessException(201, "用户不存在");
        }
        if (tokenSessionService != null) {
            tokenSessionService.disableUser(id, seconds);
        }
    }

    @Override
    public void unbanUser(Long id) {
        if (id == null || baseMapper.selectById(id) == null) {
            throw new BusinessException(201, "用户不存在");
        }
        if (tokenSessionService != null) {
            tokenSessionService.enableUser(id);
        }
    }

    @Override
    public SysUserDetailVo findDetail(Long id) {
        SysUser user = id == null ? null : getById(id);
        if (user == null) {
            return null;
        }
        SysUserDetailVo detail = new SysUserDetailVo();
        detail.setId(user.getId());
        detail.setUsername(user.getUsername());
        detail.setName(user.getName());
        detail.setPhone(user.getPhone());
        detail.setDeptId(user.getDeptId());
        detail.setStatus(user.getStatus());
        detail.setCreateTime(user.getCreateTime());
        detail.setPostIds(sysUserPostService.findUserPostIds(user.getId()));
        detail.setHasEmployeeArchive(archivePort().hasArchive(user.getId()));
        return detail;
    }

    /** 部门是用户归属的唯一来源（ADR 0057）：空表示不归属；存在但停用不允许新归属或改挂。 */
    private void ensureDeptAssignable(Long deptId) {
        if (deptId == null) {
            return;
        }
        SysDept dept = sysDeptMapper.selectById(deptId);
        if (dept == null) {
            throw new BusinessException(201, "部门不存在");
        }
        if (dept.getStatus() == null || dept.getStatus() != 1) {
            throw new BusinessException(201, "部门已停用");
        }
    }
}
