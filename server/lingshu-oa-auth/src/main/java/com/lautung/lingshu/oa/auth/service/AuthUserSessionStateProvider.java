package com.lautung.lingshu.oa.auth.service;

import com.lautung.lingshu.oa.auth.repository.SysUserRepository;
import com.lautung.lingshu.oa.security.session.UserSessionStateProvider;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * {@link UserSessionStateProvider} 的 auth 域实现：读取未软删用户的 {@code status} 与
 * {@code token_version}，供安全过滤器在无循环依赖的前提下执行会话核验（#473）。
 */
@Service
public class AuthUserSessionStateProvider implements UserSessionStateProvider {

    private final SysUserRepository userRepository;

    public AuthUserSessionStateProvider(SysUserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public Optional<UserSessionState> findByUserId(Long userId) {
        return userRepository.findSessionState(userId);
    }
}
