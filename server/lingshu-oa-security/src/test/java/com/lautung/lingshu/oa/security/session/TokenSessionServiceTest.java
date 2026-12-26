package com.lautung.lingshu.oa.security.session;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.config.SaTokenConfig;
import cn.dev33.satoken.dao.SaTokenDaoDefaultImpl;
import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.listener.SaTokenEventCenter;
import cn.dev33.satoken.listener.SaTokenListener;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.temp.SaTempUtil;
import com.lautung.lingshu.oa.model.monitor.OnlineSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenSessionServiceTest {

    private static final String CHROME_WINDOWS =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36";

    private MutableClock clock;
    private TokenSessionService service;
    private List<SaTokenListener> previousListeners;

    @BeforeEach
    void setUp() {
        SaManager.setConfig(new SaTokenConfig()
                .setTokenName("token")
                .setIsConcurrent(true)
                .setIsShare(false)
                .setIsReadCookie(false)
                .setIsReadBody(false)
                .setIsReadHeader(true)
                .setTimeout(7200)
                .setIsPrint(false));
        SaManager.setSaTokenDao(new SaTokenDaoDefaultImpl());
        previousListeners = new ArrayList<>(SaTokenEventCenter.getListenerList());
        SaTokenEventCenter.setListenerList(new ArrayList<>());

        clock = new MutableClock(Instant.parse("2026-06-01T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        SaTokenEventCenter.registerListener(new SaTokenSessionListener());
        service = new TokenSessionService(clock);
    }

    @AfterEach
    void tearDown() {
        SaTokenEventCenter.setListenerList(new ArrayList<>(previousListeners));
        SaManager.setSaTokenDao(new SaTokenDaoDefaultImpl());
    }

    @Test
    void issueTokensWritesNativeSessionMetadataAndIndexedRefreshToken() {
        TokenSessionService.TokenPair pair = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);

        assertNotNull(pair.token());
        assertNotNull(pair.refreshToken());
        assertNotNull(pair.sessionId());
        assertEquals("1", String.valueOf(StpUtil.getLoginIdByToken(pair.token())));
        assertEquals(1L, service.parseRefreshTokenUserId(pair.refreshToken()));
        assertTrue(SaTempUtil.getTempTokenList("1").contains(pair.refreshToken()));

        List<OnlineSession> sessions = service.listOnlineSessions();
        assertEquals(1, sessions.size());
        OnlineSession session = sessions.get(0);
        assertEquals(pair.sessionId(), session.sessionId());
        assertEquals(1L, session.userId());
        assertEquals("admin", session.username());
        assertEquals("管理员", session.name());
        assertEquals("203.0.113.10", session.ip());
        assertEquals("Chrome", session.browser());
        assertEquals("Windows", session.os());
        assertNotNull(session.loginTime());
        assertEquals(session.loginTime(), session.lastActive());
    }

    @Test
    void refreshReplacesAccessTokenPreservingLoginTimeAndSessionId() {
        TokenSessionService.TokenPair pair = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);
        String originalLoginTime = service.listOnlineSessions().get(0).loginTime().toString();

        clock.advance(Duration.ofMinutes(5));
        TokenSessionService.TokenPair refreshed = service.refresh(
                pair.refreshToken(), 1L, "admin", "管理员");

        assertEquals(pair.refreshToken(), refreshed.refreshToken());
        assertEquals(pair.sessionId(), refreshed.sessionId());
        assertNotEquals(pair.token(), refreshed.token());
        assertNull(StpUtil.getLoginIdByToken(pair.token()));
        assertEquals("1", String.valueOf(StpUtil.getLoginIdByToken(refreshed.token())));
        assertEquals(1L, service.parseRefreshTokenUserId(pair.refreshToken()));

        List<OnlineSession> sessions = service.listOnlineSessions();
        assertEquals(1, sessions.size());
        assertEquals(pair.sessionId(), sessions.get(0).sessionId());
        assertEquals(originalLoginTime, sessions.get(0).loginTime().toString());
        assertNotEquals(originalLoginTime, sessions.get(0).lastActive().toString());
    }

    @Test
    void singleDeviceLogoutInvalidatesOnlyItsPairedTokens() {
        TokenSessionService.TokenPair first = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);
        TokenSessionService.TokenPair second = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.11", CHROME_WINDOWS);

        service.logout(first.token(), null);

        assertNull(StpUtil.getLoginIdByToken(first.token()));
        assertNull(service.parseRefreshTokenUserId(first.refreshToken()));

        assertEquals("1", String.valueOf(StpUtil.getLoginIdByToken(second.token())));
        assertEquals(1L, service.parseRefreshTokenUserId(second.refreshToken()));

        List<OnlineSession> sessions = service.listOnlineSessions();
        assertEquals(1, sessions.size());
        assertEquals(second.sessionId(), sessions.get(0).sessionId());
    }

    @Test
    void forceLogoutKicksOutChosenSessionAndDeletesPairedRefreshToken() {
        TokenSessionService.TokenPair first = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);
        TokenSessionService.TokenPair second = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.11", CHROME_WINDOWS);

        assertTrue(service.forceLogout(first.sessionId()));
        assertFalse(service.forceLogout("no-such-session"));

        assertNull(StpUtil.getLoginIdByToken(first.token()));
        assertEquals(NotLoginException.KICK_OUT, StpUtil.stpLogic.getLoginIdNotHandle(first.token()));
        assertNull(service.parseRefreshTokenUserId(first.refreshToken()));

        assertEquals("1", String.valueOf(StpUtil.getLoginIdByToken(second.token())));
        assertEquals(1L, service.parseRefreshTokenUserId(second.refreshToken()));
        List<OnlineSession> sessions = service.listOnlineSessions();
        assertEquals(1, sessions.size());
        assertEquals(second.sessionId(), sessions.get(0).sessionId());
    }

    @Test
    void sameTerminalMutexReplacesOldAccessAndDeletesPairedRefreshToken() {
        SaManager.getConfig().setIsConcurrent(false);

        TokenSessionService.TokenPair first = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);
        TokenSessionService.TokenPair second = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.11", CHROME_WINDOWS);

        assertNull(StpUtil.getLoginIdByToken(first.token()));
        assertEquals(NotLoginException.BE_REPLACED, StpUtil.stpLogic.getLoginIdNotHandle(first.token()));
        assertNull(service.parseRefreshTokenUserId(first.refreshToken()));

        assertEquals("1", String.valueOf(StpUtil.getLoginIdByToken(second.token())));
        assertEquals(1L, service.parseRefreshTokenUserId(second.refreshToken()));
        List<OnlineSession> sessions = service.listOnlineSessions();
        assertEquals(1, sessions.size());
        assertEquals(second.sessionId(), sessions.get(0).sessionId());
    }

    @Test
    void maxLoginCountEvictsOldestSessionAndDeletesPairedRefreshToken() {
        SaManager.getConfig().setIsConcurrent(true).setMaxLoginCount(1);

        TokenSessionService.TokenPair first = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);
        TokenSessionService.TokenPair second = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.11", CHROME_WINDOWS);

        assertNull(StpUtil.getLoginIdByToken(first.token()));
        assertNull(service.parseRefreshTokenUserId(first.refreshToken()));

        assertEquals("1", String.valueOf(StpUtil.getLoginIdByToken(second.token())));
        assertEquals(1L, service.parseRefreshTokenUserId(second.refreshToken()));
        List<OnlineSession> sessions = service.listOnlineSessions();
        assertEquals(1, sessions.size());
        assertEquals(second.sessionId(), sessions.get(0).sessionId());
    }

    @Test
    void touchUpdatesLastActiveWithSixtySecondThrottle() {
        TokenSessionService.TokenPair pair = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);
        SaSession tokenSession = StpUtil.getTokenSessionByToken(pair.token());
        String initialLastActive = tokenSession.getString(TokenSessionService.KEY_LAST_ACTIVE);

        clock.advance(Duration.ofSeconds(10));
        service.touch(tokenSession);
        String afterFirstTouch = StpUtil.getTokenSessionByToken(pair.token())
                .getString(TokenSessionService.KEY_LAST_ACTIVE);
        assertNotEquals(initialLastActive, afterFirstTouch);

        clock.advance(Duration.ofSeconds(30));
        service.touch(tokenSession);
        String withinThrottle = StpUtil.getTokenSessionByToken(pair.token())
                .getString(TokenSessionService.KEY_LAST_ACTIVE);
        assertEquals(afterFirstTouch, withinThrottle);

        clock.advance(Duration.ofSeconds(31));
        service.touch(tokenSession);
        String afterWindow = StpUtil.getTokenSessionByToken(pair.token())
                .getString(TokenSessionService.KEY_LAST_ACTIVE);
        assertNotEquals(afterFirstTouch, afterWindow);
    }

    @Test
    void invalidateAllForUserRevokesAllAccessAndRefreshTokens() {
        TokenSessionService.TokenPair first = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);
        TokenSessionService.TokenPair second = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.11", CHROME_WINDOWS);
        TokenSessionService.TokenPair otherUser = service.issueTokens(
                2L, "user", "普通用户", "203.0.113.12", CHROME_WINDOWS);

        service.invalidateAllForUser(1L);

        assertNull(StpUtil.getLoginIdByToken(first.token()));
        assertNull(StpUtil.getLoginIdByToken(second.token()));
        assertNull(service.parseRefreshTokenUserId(first.refreshToken()));
        assertNull(service.parseRefreshTokenUserId(second.refreshToken()));

        assertEquals("2", String.valueOf(StpUtil.getLoginIdByToken(otherUser.token())));
        assertEquals(2L, service.parseRefreshTokenUserId(otherUser.refreshToken()));
        List<OnlineSession> sessions = service.listOnlineSessions();
        assertEquals(1, sessions.size());
        assertEquals(otherUser.sessionId(), sessions.get(0).sessionId());
    }

    @Test
    void temporaryDisableAndUntieDisableToggleSaTokenDisableState() {
        assertFalse(service.isDisabled(1L));

        service.disableUser(1L, 300);
        assertTrue(service.isDisabled(1L));

        service.enableUser(1L);
        assertFalse(service.isDisabled(1L));
    }

    @Test
    void refreshReturnsNullAndLeavesNoActiveSessionWhenRefreshTokenWasRevoked() {
        TokenSessionService.TokenPair pair = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);
        service.logout(pair.token(), pair.refreshToken());

        TokenSessionService.TokenPair resurrected = service.refresh(
                pair.refreshToken(), 1L, "admin", "管理员");

        assertNull(resurrected);
        assertTrue(service.listOnlineSessions().isEmpty());
    }

    @Test
    void onlineSessionResolutionNeverFallsBackToRawAccessToken() {
        String accessToken = StpUtil.stpLogic.createLoginSession(
                1L, new cn.dev33.satoken.stp.parameter.SaLoginParameter().setRightNowCreateTokenSession(true));
        SaSession tokenSession = StpUtil.getTokenSessionByToken(accessToken);
        tokenSession.set(TokenSessionService.KEY_USERNAME, "admin");
        tokenSession.set(TokenSessionService.KEY_LOGIN_TIME, "2026-06-01 10:00:00");
        tokenSession.set(TokenSessionService.KEY_LAST_ACTIVE, "2026-06-01 10:00:00");

        assertNull(TokenSessionService.resolveSessionId(tokenSession));
        assertTrue(service.listOnlineSessions().isEmpty());
        assertFalse(service.forceLogout(accessToken));
        assertEquals("1", String.valueOf(StpUtil.getLoginIdByToken(accessToken)));
    }

    @Test
    void refreshReturnsNullWhenRefreshPairIsMissing() {
        TokenSessionService.TokenPair pair = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);
        SaManager.getSaTokenDao().delete(TokenSessionService.refreshPairKey(pair.refreshToken()));

        TokenSessionService.TokenPair refreshed = service.refresh(
                pair.refreshToken(), 1L, "admin", "管理员");

        assertNull(refreshed);
        assertNull(SaManager.getSaTokenDao().get(TokenSessionService.refreshPairKey(pair.refreshToken())));
        assertEquals(1, service.listOnlineSessions().size());
        assertEquals(pair.sessionId(), service.listOnlineSessions().get(0).sessionId());
        assertEquals("1", String.valueOf(StpUtil.getLoginIdByToken(pair.token())));
    }

    @Test
    void logoutAndInvalidateAllDeleteRefreshTokenBeforeAccessTokenAndPair() {
        List<String> deletedKeys = new ArrayList<>();
        SaTokenDaoDefaultImpl delegate = new SaTokenDaoDefaultImpl();
        SaManager.setSaTokenDao(new cn.dev33.satoken.dao.SaTokenDao() {
            @Override
            public String get(String key) {
                return delegate.get(key);
            }

            @Override
            public void set(String key, String value, long timeout) {
                delegate.set(key, value, timeout);
            }

            @Override
            public void update(String key, String value) {
                delegate.update(key, value);
            }

            @Override
            public void delete(String key) {
                deletedKeys.add(key);
                delegate.delete(key);
            }

            @Override
            public long getTimeout(String key) {
                return delegate.getTimeout(key);
            }

            @Override
            public void updateTimeout(String key, long timeout) {
                delegate.updateTimeout(key, timeout);
            }

            @Override
            public Object getObject(String key) {
                return delegate.getObject(key);
            }

            @Override
            public <T> T getObject(String key, Class<T> classType) {
                return delegate.getObject(key, classType);
            }

            @Override
            public void setObject(String key, Object object, long timeout) {
                delegate.setObject(key, object, timeout);
            }

            @Override
            public void updateObject(String key, Object object) {
                delegate.updateObject(key, object);
            }

            @Override
            public void deleteObject(String key) {
                deletedKeys.add(key);
                delegate.deleteObject(key);
            }

            @Override
            public long getObjectTimeout(String key) {
                return delegate.getObjectTimeout(key);
            }

            @Override
            public void updateObjectTimeout(String key, long timeout) {
                delegate.updateObjectTimeout(key, timeout);
            }

            @Override
            public cn.dev33.satoken.session.SaSession getSession(String sessionId) {
                return delegate.getSession(sessionId);
            }

            @Override
            public void setSession(cn.dev33.satoken.session.SaSession session, long timeout) {
                delegate.setSession(session, timeout);
            }

            @Override
            public void updateSession(cn.dev33.satoken.session.SaSession session) {
                delegate.updateSession(session);
            }

            @Override
            public void deleteSession(String sessionId) {
                deletedKeys.add(sessionId);
                delegate.deleteSession(sessionId);
            }

            @Override
            public long getSessionTimeout(String sessionId) {
                return delegate.getSessionTimeout(sessionId);
            }

            @Override
            public void updateSessionTimeout(String sessionId, long timeout) {
                delegate.updateSessionTimeout(sessionId, timeout);
            }

            @Override
            public List<String> searchData(String prefix, String keyword, int start, int size, boolean sortType) {
                return delegate.searchData(prefix, keyword, start, size, sortType);
            }
        });

        TokenSessionService.TokenPair first = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);
        deletedKeys.clear();
        service.logout(first.token(), first.refreshToken());

        int tempDeleteIdx = deletedKeys.indexOf("token:temp-token:" + first.refreshToken());
        int pairDeleteIdx = deletedKeys.indexOf(TokenSessionService.refreshPairKey(first.refreshToken()));
        int accessDeleteIdx = deletedKeys.indexOf(StpUtil.stpLogic.splicingKeyTokenValue(first.token()));
        assertTrue(tempDeleteIdx >= 0, "temp token must be deleted");
        assertTrue(pairDeleteIdx > tempDeleteIdx, "temp token must be deleted before refresh pair");
        assertTrue(accessDeleteIdx > tempDeleteIdx, "refresh token must be deleted before access token");

        TokenSessionService.TokenPair second = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.11", CHROME_WINDOWS);
        deletedKeys.clear();
        service.invalidateAllForUser(1L);

        int tempDeleteIdx2 = deletedKeys.indexOf("token:temp-token:" + second.refreshToken());
        int pairDeleteIdx2 = deletedKeys.indexOf(TokenSessionService.refreshPairKey(second.refreshToken()));
        int accessDeleteIdx2 = deletedKeys.indexOf(StpUtil.stpLogic.splicingKeyTokenValue(second.token()));
        assertTrue(tempDeleteIdx2 >= 0, "temp token must be deleted in invalidateAllForUser");
        assertTrue(pairDeleteIdx2 > tempDeleteIdx2, "temp token must be deleted before refresh pair");
        assertTrue(accessDeleteIdx2 > tempDeleteIdx2, "refresh token must be deleted before access token");
    }

    @Test
    void forceLogoutRevokesRefreshTokenEvenAfterAccessTokenExpired() {
        TokenSessionService.TokenPair pair = service.issueTokens(
                1L, "admin", "管理员", "203.0.113.10", CHROME_WINDOWS);
        SaManager.getSaTokenDao().delete(StpUtil.stpLogic.splicingKeyTokenValue(pair.token()));
        SaManager.getSaTokenDao().deleteObject(StpUtil.stpLogic.splicingKeyTokenSession(pair.token()));

        assertNull(StpUtil.getLoginIdByToken(pair.token()));
        assertEquals(1L, service.parseRefreshTokenUserId(pair.refreshToken()));

        assertTrue(service.forceLogout(pair.sessionId()));
        assertNull(service.parseRefreshTokenUserId(pair.refreshToken()));
        assertNull(SaManager.getSaTokenDao().get(TokenSessionService.refreshPairKey(pair.refreshToken())));
        assertNull(service.refresh(pair.refreshToken(), 1L, "admin", "管理员"));
        assertFalse(service.forceLogout(pair.sessionId()));
    }

    private static final class MutableClock extends Clock {
        private Instant current;
        private final ZoneId zone;

        private MutableClock(Instant current, ZoneId zone) {
            this.current = current;
            this.zone = zone;
        }

        void advance(Duration duration) {
            current = current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(current, zone);
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
