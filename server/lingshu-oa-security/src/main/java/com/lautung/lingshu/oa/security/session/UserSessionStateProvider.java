package com.lautung.lingshu.oa.security.session;

import java.util.Optional;

/**
 * 用户会话核验状态的只读端口（由 {@code lingshu-oa-auth} 实现）：
 * 提供账号启用态与当前 {@code token_version}，使 {@code security} 在保持
 * 模块依赖无环的前提下核验凭证版本与停用一致性。
 */
public interface UserSessionStateProvider {

    record UserSessionState(int status, long tokenVersion) {
    }

    /** 查询未软删用户的会话状态；用户不存在或已软删时返回 {@link Optional#empty()}。 */
    Optional<UserSessionState> findByUserId(Long userId);
}
