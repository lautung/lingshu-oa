package com.lautung.lingshu.oa.auth.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePort;
import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePorts;
import com.lautung.lingshu.oa.auth.repository.SysDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserRepository;
import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.auth.service.SysUserPostService;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.security.custom.AccountStatus;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.password.PasswordCodec;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.vo.system.SysUserDetailVo;
import com.lautung.lingshu.oa.vo.system.SysUserQueryVo;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.io.Serializable;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * <p>
 * 用户表 服务实现类
 * </p>
 *
 * @since 2023-02-02
 */
@Service
public class SysUserServiceImpl implements SysUserService {

    private final SysUserRepository userRepository;

    private final SysDeptRepository deptRepository;

    private final SysPostService sysPostService;

    private final SysUserPostService sysUserPostService;

    private final TokenSessionService tokenSessionService;

    private final PasswordCodec passwordCodec;

    /**
     * 人事档案只读端口（#376，ADR 0071）：hr 未装配时按无档案处理。
     * 用 {@link ObjectProvider} 而不是直接注入，避免 auth 对 hr 的 bean 注册顺序产生依赖。
     */
    private final ObjectProvider<EmployeeArchivePort> employeeArchivePort;

    public SysUserServiceImpl(SysUserRepository userRepository,
                              SysDeptRepository deptRepository,
                              SysPostService sysPostService,
                              SysUserPostService sysUserPostService,
                              TokenSessionService tokenSessionService,
                              PasswordCodec passwordCodec,
                              ObjectProvider<EmployeeArchivePort> employeeArchivePort) {
        this.userRepository = userRepository;
        this.deptRepository = deptRepository;
        this.sysPostService = sysPostService;
        this.sysUserPostService = sysUserPostService;
        this.tokenSessionService = tokenSessionService;
        this.passwordCodec = passwordCodec;
        this.employeeArchivePort = employeeArchivePort;
    }

    private EmployeeArchivePort archivePort() {
        return EmployeeArchivePorts.resolve(employeeArchivePort);
    }

    //更新状态：只写 status 列与 update_time，目标不存在显式 201 拒绝，重复启用不踢全端会话（#474）。
    @Transactional
    @Override
    public void updateStatus(Long id, Integer status) {
        if (status == null || (status != 0 && status != 1)) {
            throw new BusinessException(201, "状态只能为 0 或 1");
        }
        SysUser existing = id == null ? null : userRepository.getById(id);
        if (existing == null) {
            throw new BusinessException(201, "用户不存在");
        }
        if (userRepository.updateStatus(id, status) <= 0) {
            throw new BusinessException(201, "用户不存在");
        }
        boolean wasDisabled = !AccountStatus.isEnabled(existing.getStatus());
        syncTokenVersionOnDisable(id, status);
        runAfterCommit(() -> syncSessionForStatusTransition(id, status, wasDisabled, false));
    }

    //改密：写入新哈希并递增令牌版本，同时作废全部在线 Access/Refresh 令牌
    @Override
    public void changePassword(Long id, String encodedPassword) {
        if (id == null || userRepository.changePassword(id, encodedPassword) <= 0) {
            throw new BusinessException(201, "用户不存在");
        }
        runAfterCommit(() -> tokenSessionService.invalidateAllForUser(id));
    }

    @Transactional
    @Override
    public void resetPassword(Long id, String rawNewPassword) {
        if (id == null || userRepository.getById(id) == null) {
            throw new BusinessException(201, "用户不存在");
        }
        changePassword(id, passwordCodec.encode(rawNewPassword));
    }

    @Override
    public void upgradePassword(Long id, String encodedPassword) {
        userRepository.upgradePassword(id, encodedPassword);
    }

    //头像对象键只写 head_url 列，走实体更新让公共字段处理器刷新 update_time（ADR 0031）。
    @Override
    public boolean updateHeadUrl(Long id, String headUrl) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setHeadUrl(headUrl);
        return userRepository.updateById(user);
    }

    //根据用户名进行查询
    @Override
    public SysUser getUserByUserName(String username) {
        return userRepository.findByUsername(username);
    }

    //用户名唯一（ADR 0042）：查重先行给出命名拒绝，并发漏网由唯一索引兜底并翻译成同一文案。
    @Override
    public boolean save(SysUser user) {
        ensureUsernameAvailable(user.getUsername(), null);
        try {
            return userRepository.save(user);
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
            return userRepository.updateById(user);
        } catch (DuplicateKeyException duplicate) {
            throw duplicateUsername();
        }
    }

    @Override
    public SysUser getById(Serializable id) {
        return userRepository.getById(id);
    }

    @Override
    public List<SysUser> listByIds(Collection<? extends Serializable> ids) {
        return userRepository.listByIds(ids);
    }

    @Override
    public List<SysUser> listByUsernames(Collection<String> usernames) {
        return userRepository.listByUsernames(usernames);
    }

    @Override
    public IPage<SysUser> findUserPage(Page<SysUser> page, SysUserQueryVo query,
                                       List<Long> deptSubtreeIds, DataScope scope) {
        return userRepository.pageUsers(page, query, deptSubtreeIds, scope, false);
    }

    @Override
    public IPage<SysUser> findUserExportPage(Page<SysUser> page, SysUserQueryVo query,
                                             List<Long> deptSubtreeIds, DataScope scope) {
        return userRepository.pageUsers(page, query, deptSubtreeIds, scope, true);
    }

    //删除让位（ADR 0042）：软删行对查询不可见但仍占唯一索引，同事务先置空用户名再软删，同时作废会话避免 2h Access Token 继续命中已删除用户。
    @Transactional
    @Override
    public boolean removeById(Serializable id) {
        if (id == null) {
            return false;
        }
        rejectArchivedRemoval(List.of(id));
        userRepository.releaseUsername(id);
        boolean removed = userRepository.removeById(id);
        if (removed) {
            invalidateUsersAfterCommit(List.of(id));
        }
        return removed;
    }

    @Transactional
    @Override
    public boolean removeByIds(Collection<?> ids) {
        if (ids == null || ids.isEmpty()) {
            return false;
        }
        List<?> nonNullIds = ids.stream().filter(Objects::nonNull).toList();
        if (nonNullIds.isEmpty()) {
            return false;
        }
        rejectArchivedRemoval(nonNullIds);
        userRepository.releaseUsernames(nonNullIds);
        boolean removed = userRepository.removeByIds(nonNullIds);
        if (removed) {
            invalidateUsersAfterCommit(nonNullIds);
        }
        return removed;
    }

    /**
     * 删除保护（#376，ADR 0071；批量化 #474）：已绑定人事档案的账号不允许删除——账号删除会留下
     * 不可逆的档案断链，历史不可读；这类员工只能走离职。
     */
    private void rejectArchivedRemoval(Collection<?> ids) {
        List<Long> userIds = ids.stream()
                .map(TokenSessionService::parseLoginId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (userIds.isEmpty()) {
            return;
        }
        Set<Long> archivedUserIds = archivePort().findArchivedUserIds(userIds);
        if (!archivedUserIds.isEmpty()) {
            throw new BusinessException(201, "该用户已绑定人事档案，不允许删除，请先办理离职");
        }
    }

    private void invalidateUsersAfterCommit(Collection<?> ids) {
        if (ids.isEmpty()) {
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
        if (userRepository.existsByUsernameExcluding(username, excludeId)) {
            throw duplicateUsername();
        }
    }

    private static BusinessException duplicateUsername() {
        return new BusinessException(201, "用户名已存在");
    }

    @Override
    public Map<String, Object> getCurrentUser() {
        Long userId = LoginUserInfoHelper.getUserId();
        SysUser sysUser = userId == null ? null : userRepository.getById(userId);
        if (sysUser == null) {
            throw new BusinessException(201, "用户不存在");
        }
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
    public void updateUser(SysUser user, List<Long> postIds, String rawPassword) {
        SysUser existing = user.getId() == null ? null : userRepository.getById(user.getId());
        if (existing == null) {
            throw new BusinessException(201, "用户不存在");
        }
        List<Long> normalized = postIds == null ? null : sysPostService.validateAssignablePostIds(postIds);
        // 档案护栏先于部门存在性校验：有档案用户本就不许改归属，报错应指向真正原因（#376）。
        rejectArchivedOrganizationChange(existing, user, normalized);
        // 仅当目标部门发生变更时才校验启用态：所属部门已被停用时，不阻塞修改姓名/手机/状态等非归属资料（#474）。
        if (user.getDeptId() != null
                && !Objects.equals(user.getDeptId(), existing.getDeptId())) {
            ensureDeptAssignable(user.getDeptId());
        }
        boolean passwordUpdated = StringUtils.hasText(rawPassword)
                && !passwordCodec.matches(rawPassword, existing.getPassword());
        String encodedPassword = passwordUpdated ? passwordCodec.encode(rawPassword) : null;
        // 密码列只由同一事务内的 changePassword 写，避免 updateById 直接覆盖哈希或漏推 token_version。
        user.setPassword(null);
        if (!updateById(user)) {
            throw new BusinessException(201, "用户不存在");
        }
        if (normalized != null) {
            sysUserPostService.replaceUserPosts(user.getId(), normalized);
        }
        if (encodedPassword != null && userRepository.changePassword(user.getId(), encodedPassword) <= 0) {
            throw new BusinessException(201, "用户不存在");
        }
        Long targetId = user.getId();
        Integer requestedStatus = user.getStatus();
        boolean wasDisabled = !AccountStatus.isEnabled(existing.getStatus());
        syncTokenVersionOnDisable(targetId, requestedStatus);
        runAfterCommit(() -> {
            if (passwordUpdated) {
                tokenSessionService.invalidateAllForUser(targetId);
            }
            syncSessionForStatusTransition(targetId, requestedStatus, wasDisabled, passwordUpdated);
        });
    }

    private void syncTokenVersionOnDisable(Long userId, Integer requestedStatus) {
        if (requestedStatus != null && !AccountStatus.isEnabled(requestedStatus)) {
            userRepository.bumpTokenVersion(userId);
        }
    }

    private void syncSessionForStatusTransition(
            Long userId,
            Integer requestedStatus,
            boolean wasDisabled,
            boolean alreadyInvalidated
    ) {
        if (requestedStatus == null) {
            return;
        }
        if (!AccountStatus.isEnabled(requestedStatus)) {
            tokenSessionService.disableUser(userId);
        } else if (wasDisabled || tokenSessionService.isDisabled(userId)) {
            if (!alreadyInvalidated) {
                // 重新启用前先清掉停用前签发的全部 Access/Refresh 令牌，防止旧凭证随解封复活。
                tokenSessionService.invalidateAllForUser(userId);
            }
            tokenSessionService.enableUser(userId);
        }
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
        if (userRepository.updateOrganization(userId, deptId, new Date()) <= 0) {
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
        if (userRepository.bumpTokenVersion(userId) <= 0
                || userRepository.deactivate(userId, new Date()) <= 0) {
            throw new BusinessException(201, "用户不存在");
        }
        runAfterCommit(() -> tokenSessionService.disableUser(userId));
    }

    @Override
    public void banUser(Long id, long seconds) {
        if (seconds <= 0) {
            throw new BusinessException(201, "封禁时长必须大于 0 秒");
        }
        if (Objects.equals(id, LoginUserInfoHelper.getUserId())) {
            throw new BusinessException(201, "不能封禁当前登录用户");
        }
        SysUser user = id == null ? null : userRepository.getById(id);
        if (user == null) {
            throw new BusinessException(201, "用户不存在");
        }
        if (!AccountStatus.isEnabled(user.getStatus()) || tokenSessionService.isPermanentlyDisabled(id)) {
            throw new BusinessException(201, "账号已停用，不能进行临时封禁");
        }
        tokenSessionService.disableUser(id, seconds);
    }

    @Override
    public void unbanUser(Long id) {
        SysUser user = id == null ? null : userRepository.getById(id);
        if (user == null) {
            throw new BusinessException(201, "用户不存在");
        }
        if (!AccountStatus.isEnabled(user.getStatus())) {
            throw new BusinessException(201, "账号已停用，不能通过解封恢复");
        }
        tokenSessionService.enableUser(id);
    }

    @Override
    public SysUserDetailVo findDetail(Long id) {
        return findDetail(id, DataScope.unrestricted());
    }

    @Override
    public SysUserDetailVo findDetail(Long id, DataScope scope) {
        SysUser user = userRepository.findByIdInScope(id, scope).orElse(null);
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
        SysDept dept = deptRepository.getById(deptId);
        if (dept == null) {
            throw new BusinessException(201, "部门不存在");
        }
        if (dept.getStatus() == null || dept.getStatus() != 1) {
            throw new BusinessException(201, "部门已停用");
        }
    }
}
