package com.lautung.lingshu.oa.attendance.service.impl;

import com.lautung.lingshu.oa.attendance.repository.AttendanceUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.security.custom.AccountStatus;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 考勤成员可见性与启用状态校验（#494 中 42b）：
 * 写路径分离「用户不存在」/「成员不在数据范围内」/「成员账号已停用，禁止操作」；
 * 读路径不区分不存在与范围外，避免枚举用户，并允许查停用账号历史。
 */
final class AttendanceUserSupport {

    private static final String USER_NOT_FOUND = "用户不存在";

    private static final String OUT_OF_SCOPE = "成员不在数据范围内";

    private static final String DISABLED = "成员账号已停用，禁止操作";

    private AttendanceUserSupport() {
    }

    /** 读路径（含停用账号）：不存在与范围外同一句，不泄露用户是否存在。 */
    static SysUser requireReadableUser(AttendanceUserRepository userRepository,
                                       Long userId,
                                       DataScope scope) {
        SysUser user = userId == null ? null : userRepository.getById(userId);
        if (user == null || !userRepository.isUserInScope(userId, scope)) {
            throw new BusinessException(201, OUT_OF_SCOPE);
        }
        return user;
    }

    static SysUser requireVisibleUser(AttendanceUserRepository userRepository,
                                      Long userId,
                                      DataScope scope) {
        SysUser user = userId == null ? null : userRepository.getById(userId);
        if (user == null) {
            throw new BusinessException(201, USER_NOT_FOUND);
        }
        if (!userRepository.isUserInScope(userId, scope)) {
            throw new BusinessException(201, OUT_OF_SCOPE);
        }
        return user;
    }

    static void requireEnabledVisibleUser(AttendanceUserRepository userRepository,
                                          Long userId,
                                          DataScope scope) {
        requireEnabled(requireVisibleUser(userRepository, userId, scope));
    }

    /**
     * 批量版写路径校验（#492 批量发放）：一次读用户、一次读数据范围命中集合，
     * 按入参顺序逐个判「不存在 → 范围外 → 停用」，错误文案与优先级与单条版一致。
     */
    static void requireEnabledVisibleUsers(AttendanceUserRepository userRepository,
                                           Collection<Long> userIds,
                                           DataScope scope) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        Map<Long, SysUser> users = userRepository.listByIds(userIds).stream()
                .collect(Collectors.toMap(SysUser::getId, Function.identity()));
        Set<Long> scoped = userRepository.listScopedUserIds(userIds, scope);
        for (Long userId : userIds) {
            SysUser user = users.get(userId);
            if (user == null) {
                throw new BusinessException(201, USER_NOT_FOUND);
            }
            if (!scoped.contains(userId)) {
                throw new BusinessException(201, OUT_OF_SCOPE);
            }
            requireEnabled(user);
        }
    }

    private static void requireEnabled(SysUser user) {
        if (!AccountStatus.isEnabled(user.getStatus())) {
            throw new BusinessException(201, DISABLED);
        }
    }
}
