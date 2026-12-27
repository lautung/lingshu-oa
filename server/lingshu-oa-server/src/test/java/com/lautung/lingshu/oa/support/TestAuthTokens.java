package com.lautung.lingshu.oa.support;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.stp.parameter.SaLoginParameter;
import cn.dev33.satoken.temp.SaTempUtil;
import com.lautung.lingshu.oa.model.monitor.SessionTime;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.security.session.UserSessionStateProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * 合同测试专用的 Sa-Token 令牌夹具（#352 替换旧 JwtHelper 夹具）。
 */
@Component
@Profile("test")
public class TestAuthTokens {

    private final UserSessionStateProvider userSessionStateProvider;

    public TestAuthTokens(UserSessionStateProvider userSessionStateProvider) {
        this.userSessionStateProvider = userSessionStateProvider;
    }

    public String token(long userId, String username) {
        long tokenVersion = userSessionStateProvider.findByUserId(userId)
                .map(UserSessionStateProvider.UserSessionState::tokenVersion)
                .orElse(0L);
        return token(userId, username, tokenVersion);
    }

    public String token(long userId, String username, long tokenVersion) {
        String sessionId = UUID.randomUUID().toString();
        SaLoginParameter loginParameter = new SaLoginParameter()
                .setRightNowCreateTokenSession(true);
        String accessToken = StpUtil.stpLogic.createLoginSession(userId, loginParameter);
        SaSession tokenSession = StpUtil.getTokenSessionByToken(accessToken);
        String now = new SessionTime(LocalDateTime.now()).toString();
        Map<String, Object> dataMap = tokenSession.getDataMap();
        dataMap.put(TokenSessionService.KEY_SESSION_ID, sessionId);
        dataMap.put(TokenSessionService.KEY_USERNAME, username);
        dataMap.put(TokenSessionService.KEY_NAME, username);
        dataMap.put(TokenSessionService.KEY_USER_AGENT, "");
        dataMap.put(TokenSessionService.KEY_BROWSER, "Unknown");
        dataMap.put(TokenSessionService.KEY_OS, "Unknown");
        dataMap.put(TokenSessionService.KEY_LOGIN_TIME, now);
        dataMap.put(TokenSessionService.KEY_LAST_ACTIVE, now);
        dataMap.put(TokenSessionService.KEY_TOKEN_VERSION, tokenVersion);
        tokenSession.update();
        return accessToken;
    }

    public String sessionIdOf(String accessToken) {
        SaSession ts = StpUtil.stpLogic.getTokenSessionByToken(accessToken, false);
        return ts == null ? null : ts.getString(TokenSessionService.KEY_SESSION_ID);
    }

    /** 模拟 Access Token 自然过期（保留 Refresh Token）。 */
    public void expireAccessToken(String accessToken) {
        SaManager.getSaTokenDao().delete(StpUtil.stpLogic.splicingKeyTokenValue(accessToken));
        SaManager.getSaTokenDao().deleteObject(StpUtil.stpLogic.splicingKeyTokenSession(accessToken));
    }

    /** 生成一个已失效的 Refresh Token，用于测试过期续期拒绝语义。 */
    public String expiredRefreshToken(long userId) {
        String token = SaTempUtil.createToken(String.valueOf(userId), 600L);
        SaTempUtil.deleteToken(token);
        return token;
    }
}
