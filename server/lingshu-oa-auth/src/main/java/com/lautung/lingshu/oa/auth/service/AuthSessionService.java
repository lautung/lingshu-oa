package com.lautung.lingshu.oa.auth.service;

import com.lautung.lingshu.oa.common.result.AuthFailureSemantics;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.security.custom.AccountStatus;
import com.lautung.lingshu.oa.security.login.LoginAttemptLimiter;
import com.lautung.lingshu.oa.security.login.LoginAudit;
import com.lautung.lingshu.oa.security.login.LoginEvent;
import com.lautung.lingshu.oa.security.login.LoginEventType;
import com.lautung.lingshu.oa.security.password.PasswordCodec;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import org.springframework.stereotype.Service;

/**
 * 登录与续期会话业务服务：收拢限流、查库校验、历史 MD5 透明升级、Sa-Token 双令牌签发与审计，
 * 使 {@code IndexController} 保持纯传输层适配（#346）。
 */
@Service
public class AuthSessionService {

    private static final String LOGIN_TOO_FREQUENT_MESSAGE = "登录尝试过于频繁，请稍后再试";

    private final SysUserService sysUserService;
    private final TokenSessionService tokenSessionService;
    private final LoginAttemptLimiter loginAttemptLimiter;
    private final PasswordCodec passwordCodec;
    private final LoginAudit loginAudit;

    public AuthSessionService(
            SysUserService sysUserService,
            TokenSessionService tokenSessionService,
            LoginAttemptLimiter loginAttemptLimiter,
            PasswordCodec passwordCodec,
            LoginAudit loginAudit) {
        this.sysUserService = sysUserService;
        this.tokenSessionService = tokenSessionService;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.passwordCodec = passwordCodec;
        this.loginAudit = loginAudit;
    }

    public sealed interface AuthOutcome permits AuthOutcome.Success, AuthOutcome.Failure {
        record Success(TokenSessionService.TokenPair tokenPair) implements AuthOutcome {}

        record Failure(AuthFailureSemantics failure, String messageOverride) implements AuthOutcome {
            static Failure of(AuthFailureSemantics failure) {
                return new Failure(failure, null);
            }

            static Failure of(AuthFailureSemantics failure, String messageOverride) {
                return new Failure(failure, messageOverride);
            }
        }
    }

    public AuthOutcome login(String username, String rawPassword, String sourceAddress, String userAgent) {
        if (loginAttemptLimiter.isBlocked(username, sourceAddress)) {
            loginAudit.recordLogOnly(new LoginEvent(
                    LoginEventType.LOCKED, username, sourceAddress, userAgent, "登录尝试过于频繁，未校验密码"));
            return AuthOutcome.Failure.of(AuthFailureSemantics.INVALID_TOKEN, LOGIN_TOO_FREQUENT_MESSAGE);
        }

        SysUser user = sysUserService.getUserByUserName(username);
        if (user == null || !passwordCodec.matches(rawPassword, user.getPassword())) {
            loginAttemptLimiter.recordFailure(username, sourceAddress, userAgent);
            return AuthOutcome.Failure.of(AuthFailureSemantics.INVALID_TOKEN);
        }

        if (loginAttemptLimiter.isBlocked(username, sourceAddress)) {
            loginAudit.recordLogOnly(new LoginEvent(
                    LoginEventType.LOCKED, username, sourceAddress, userAgent, "登录尝试过于频繁，未签发令牌"));
            return AuthOutcome.Failure.of(AuthFailureSemantics.INVALID_TOKEN, LOGIN_TOO_FREQUENT_MESSAGE);
        }

        if (!AccountStatus.isEnabled(user.getStatus())) {
            loginAudit.record(new LoginEvent(
                    LoginEventType.FAILURE, username, sourceAddress, userAgent, "账号已停用"));
            return AuthOutcome.Failure.of(AuthFailureSemantics.ACCOUNT_DISABLED);
        }

        if (tokenSessionService.isDisabled(user.getId())) {
            loginAudit.record(new LoginEvent(
                    LoginEventType.FAILURE, username, sourceAddress, userAgent, "账号已封禁"));
            return AuthOutcome.Failure.of(
                    AuthFailureSemantics.forDisableTime(tokenSessionService.getDisableTime(user.getId())));
        }

        if (passwordCodec.upgradeEncoding(user.getPassword())) {
            sysUserService.upgradePassword(user.getId(), passwordCodec.encode(rawPassword));
        }

        loginAttemptLimiter.recordSuccess(username, sourceAddress);
        TokenSessionService.TokenPair tokenPair = tokenSessionService.issueTokens(
                user.getId(),
                user.getUsername(),
                user.getName(),
                sourceAddress,
                userAgent,
                user.tokenVersionOrDefault());
        loginAudit.record(new LoginEvent(LoginEventType.SUCCESS, username, sourceAddress, userAgent, null));
        return new AuthOutcome.Success(tokenPair);
    }

    public AuthOutcome refresh(String refreshToken) {
        Long userId = tokenSessionService.parseRefreshTokenUserId(refreshToken);
        if (userId == null) {
            return AuthOutcome.Failure.of(AuthFailureSemantics.INVALID_TOKEN);
        }
        if (tokenSessionService.isDisabled(userId)) {
            return AuthOutcome.Failure.of(
                    AuthFailureSemantics.forDisableTime(tokenSessionService.getDisableTime(userId)));
        }
        SysUser user = sysUserService.getById(userId);
        if (user == null) {
            tokenSessionService.deleteRefreshToken(refreshToken);
            return AuthOutcome.Failure.of(AuthFailureSemantics.INVALID_TOKEN);
        }
        if (!AccountStatus.isEnabled(user.getStatus())) {
            return AuthOutcome.Failure.of(AuthFailureSemantics.ACCOUNT_DISABLED);
        }

        TokenSessionService.TokenPair refreshed = tokenSessionService.refresh(
                refreshToken,
                user.getId(),
                user.getUsername(),
                user.getName(),
                user.tokenVersionOrDefault());
        if (refreshed == null) {
            return AuthOutcome.Failure.of(AuthFailureSemantics.INVALID_TOKEN);
        }
        return new AuthOutcome.Success(refreshed);
    }
}
