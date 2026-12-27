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
 * 分离「用户不存在」/「成员不在数据范围内」/「成员账号已停用，禁止操作」；
 * 读历史路径只校验可见性（允许查停用账号历史），写路径额外拦截停用账号。
 */
final class AttendanceUserSupport {

    private AttendanceUserSupport() {
    }

    static SysUser requireVisibleUser(AttendanceUserRepository userRepository,
                                      Long userId,
                                      DataScope scope) {
        SysUser user = userId == null ? null : userRepository.getById(userId);
        if (user == null) {
            throw new BusinessException(201, "用户不存在");
        }
        if (!userRepository.isUserInScope(userId, scope)) {
            throw new BusinessException(201, "成员不在数据范围内");
        }
        return user;
    }

    static void requireEnabledVisibleUser(AttendanceUserRepository userRepository,
                                          Long userId,
                                          DataScope scope) {
        SysUser user = requireVisibleUser(userRepository, userId, scope);
        if (!AccountStatus.isEnabled(user.getStatus())) {
            throw new BusinessException(201, "成员账号已停用，禁止操作");
        }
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
                throw new BusinessException(201, "用户不存在");
            }
            if (!scoped.contains(userId)) {
                throw new BusinessException(201, "成员不在数据范围内");
            }
            if (!AccountStatus.isEnabled(user.getStatus())) {
                throw new BusinessException(201, "成员账号已停用，禁止操作");
            }
        }
    }
}
