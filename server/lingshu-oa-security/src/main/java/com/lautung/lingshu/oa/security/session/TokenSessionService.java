package com.lautung.lingshu.oa.security.session;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.SaHolder;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.stp.parameter.SaLoginParameter;
import cn.dev33.satoken.temp.SaTempUtil;
import com.lautung.lingshu.oa.common.result.AuthFailureSemantics;
import com.lautung.lingshu.oa.model.monitor.OnlineSession;
import com.lautung.lingshu.oa.model.monitor.SessionTime;
import com.lautung.lingshu.oa.security.login.UserAgentParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Sa-Token 有状态双令牌生命周期服务（#352/#353）：
 * <ul>
 *     <li>Access Token（2 小时）与在线会话元数据统一由 {@link StpUtil} / {@link SaSession} 管理。</li>
 *     <li>Refresh Token（7 天固定有效期、不轮换）由带索引 {@link SaTempUtil} 管理，并与 Access Token 双向配对。</li>
 *     <li>单端退出/强退与同端顶号同步作废配对 Refresh Token；改密/重置密码触发全端双令牌同步失效；停用/封禁联动 Sa-Token 封禁态。</li>
 * </ul>
 */
public class TokenSessionService {

    private static final Logger log = LoggerFactory.getLogger(TokenSessionService.class);

    public static final long REFRESH_TOKEN_TTL_SECONDS = 7 * 24 * 60 * 60L;
    public static final String DEFAULT_SAFE_SERVICE = AuthFailureSemantics.DEFAULT_SAFE_SERVICE;
    public static final long DEFAULT_SAFE_TIMEOUT_SECONDS = 120L;
    static final long TOUCH_THROTTLE_MILLIS = 60_000L;
    static final long REFRESH_DEDUP_WINDOW_MILLIS = 5_000L;

    public static final String KEY_SESSION_ID = "sessionId";
    public static final String KEY_REFRESH_TOKEN = "refreshToken";
    public static final String KEY_USERNAME = "username";
    public static final String KEY_NAME = "name";
    public static final String KEY_IP = "ip";
    public static final String KEY_USER_AGENT = "userAgent";
    public static final String KEY_BROWSER = "browser";
    public static final String KEY_OS = "os";
    public static final String KEY_LOGIN_TIME = "loginTime";
    public static final String KEY_LAST_ACTIVE = "lastActive";
    public static final String KEY_LAST_TOUCH_AT = "lastTouchAt";
    public static final String KEY_ROTATED = "rotated";
    public static final String KEY_TOKEN_VERSION = "tokenVersion";

    private static final String REFRESH_PAIR_PREFIX = "satoken:refresh-pair:";
    private static final String SESSION_REFRESH_PREFIX = "satoken:session-refresh:";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final Clock clock;
    private final RedisSessionMutex sessionMutex;

    public TokenSessionService(RedisTemplate<String, String> redisTemplate) {
        this(redisTemplate, Clock.systemDefaultZone());
    }

    public TokenSessionService(RedisTemplate<String, String> redisTemplate, Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.sessionMutex = new RedisSessionMutex(
                Objects.requireNonNull(redisTemplate, "redisTemplate"));
    }

    public record TokenPair(String token, String refreshToken, String sessionId) {
    }

    private record RefreshPair(
            String accessToken,
            String sessionId,
            Long userId,
            String username,
            String name,
            String ip,
            String userAgent,
            String loginTime,
            Long lastRefreshedAt,
            Long tokenVersion,
            Long accessExpiresAtMillis
    ) {
        long tokenVersionOrDefault() {
            return tokenVersion == null ? 0L : tokenVersion;
        }
    }

    private record SessionPrincipal(
            Long userId,
            String username,
            String name,
            String ip,
            String userAgent,
            long tokenVersion
    ) {
    }

    private record TokenWriteContext(
            String accessToken,
            String refreshToken,
            String sessionId,
            SessionPrincipal principal,
            String loginTime,
            String lastActive,
            Long lastRefreshedAt,
            Long accessExpiresAtMillis
    ) {
    }

    public TokenPair issueTokens(
            Long userId,
            String username,
            String name,
            String ip,
            String userAgent
    ) {
        return issueTokens(userId, username, name, ip, userAgent, 0L);
    }

    public TokenPair issueTokens(
            Long userId,
            String username,
            String name,
            String ip,
            String userAgent,
            long tokenVersion
    ) {
        Objects.requireNonNull(userId, "userId");
        return sessionMutex.withUserLock(userId, () -> {
            String sessionId = UUID.randomUUID().toString();
            SaLoginParameter loginParameter = new SaLoginParameter()
                    .setRightNowCreateTokenSession(true);

            long nowMillis = clock.millis();
            String accessToken = loginAndGetToken(userId, loginParameter);
            String refreshToken = SaTempUtil.createToken(String.valueOf(userId), REFRESH_TOKEN_TTL_SECONDS, true);
            String loginTime = new SessionTime(LocalDateTime.ofInstant(
                    java.time.Instant.ofEpochMilli(nowMillis), clock.getZone())).toString();
            String normalizedUa = userAgent == null ? "" : userAgent;
            Long accessExpiresAtMillis = resolveAccessExpiresAtMillis(accessToken, nowMillis);
            TokenWriteContext writeContext = new TokenWriteContext(
                    accessToken,
                    refreshToken,
                    sessionId,
                    new SessionPrincipal(userId, username, name, ip, normalizedUa, tokenVersion),
                    loginTime,
                    loginTime,
                    null,
                    accessExpiresAtMillis);

            writeTokenSessionMetadata(writeContext);
            saveRefreshPair(writeContext, REFRESH_TOKEN_TTL_SECONDS);

            return new TokenPair(accessToken, refreshToken, sessionId);
        });
    }

    public Long parseRefreshTokenUserId(String refreshToken) {
        if (!StringUtils.hasText(refreshToken)) {
            return null;
        }
        return parseLoginId(SaTempUtil.parseToken(refreshToken.trim()));
    }

    public boolean isDisabled(Long userId) {
        return userId != null && StpUtil.isDisable(userId);
    }

    public long getDisableTime(Long userId) {
        return userId == null ? -2L : StpUtil.getDisableTime(userId);
    }

    public boolean isPermanentlyDisabled(Long userId) {
        return userId != null && StpUtil.isDisable(userId) && StpUtil.getDisableTime(userId) == -1L;
    }

    public TokenPair refresh(
            String refreshToken,
            Long userId,
            String username,
            String name
    ) {
        return refresh(refreshToken, userId, username, name, 0L);
    }

    public TokenPair refresh(
            String refreshToken,
            Long userId,
            String username,
            String name,
            long expectedTokenVersion
    ) {
        if (!StringUtils.hasText(refreshToken) || userId == null) {
            return null;
        }
        String trimmedRefresh = refreshToken.trim();
        return sessionMutex.withUserLock(userId, () -> {
            Long parsedUserId = parseRefreshTokenUserId(trimmedRefresh);
            long remainingTtl = SaTempUtil.getTimeout(trimmedRefresh);
            if (!Objects.equals(parsedUserId, userId) || (remainingTtl <= 0 && remainingTtl != -1)) {
                return null;
            }

            RefreshPair pair = getRefreshPair(trimmedRefresh);
            if (pair == null
                    || !StringUtils.hasText(pair.sessionId())
                    || (pair.userId() != null && !Objects.equals(pair.userId(), userId))) {
                return null;
            }
            if (pair.tokenVersionOrDefault() != expectedTokenVersion) {
                deleteRefreshTokenAndPair(trimmedRefresh);
                return null;
            }
            long nowMillis = clock.millis();
            if (pair.lastRefreshedAt() != null
                    && (nowMillis - pair.lastRefreshedAt()) < REFRESH_DEDUP_WINDOW_MILLIS
                    && isActiveSharedAccessToken(pair, userId, expectedTokenVersion, nowMillis)) {
                return new TokenPair(pair.accessToken(), trimmedRefresh, pair.sessionId());
            }
            String oldAccessToken = pair.accessToken();
            String sessionId = pair.sessionId();
            String ip = pair.ip() == null ? "" : pair.ip();
            String userAgent = pair.userAgent() == null ? "" : pair.userAgent();
            String loginTime = pair.loginTime();
            String now = new SessionTime(LocalDateTime.ofInstant(
                    java.time.Instant.ofEpochMilli(nowMillis), clock.getZone())).toString();
            if (!StringUtils.hasText(loginTime)) {
                loginTime = now;
            }

            if (StringUtils.hasText(oldAccessToken)) {
                SaSession oldTokenSession = StpUtil.stpLogic.getTokenSessionByToken(oldAccessToken, false);
                if (oldTokenSession != null) {
                    oldTokenSession.set(KEY_ROTATED, Boolean.TRUE);
                }
                StpUtil.logoutByTokenValue(oldAccessToken);
            }

            SaLoginParameter loginParameter = new SaLoginParameter()
                    .setRightNowCreateTokenSession(true);
            String newAccessToken = loginAndGetToken(userId, loginParameter);
            Long accessExpiresAtMillis = resolveAccessExpiresAtMillis(newAccessToken, nowMillis);
            TokenWriteContext writeContext = new TokenWriteContext(
                    newAccessToken,
                    trimmedRefresh,
                    sessionId,
                    new SessionPrincipal(userId, username, name, ip, userAgent, expectedTokenVersion),
                    loginTime,
                    now,
                    nowMillis,
                    accessExpiresAtMillis);
            writeTokenSessionMetadata(writeContext);

            long ttlAfter = SaTempUtil.getTimeout(trimmedRefresh);
            if (ttlAfter <= 0 && ttlAfter != -1) {
                StpUtil.logoutByTokenValue(newAccessToken);
                return null;
            }
            saveRefreshPair(writeContext, ttlAfter);
            return new TokenPair(newAccessToken, trimmedRefresh, sessionId);
        });
    }

    /** 60 秒节流刷新在线会话的最后活跃时间；通过 {@code SaSession.update()} 保持原 TTL 不续期。 */
    public void touch(SaSession tokenSession) {
        if (tokenSession == null) {
            return;
        }
        long nowMillis = clock.millis();
        Long lastTouchAt = parseLoginId(tokenSession.get(KEY_LAST_TOUCH_AT));
        if (lastTouchAt != null && (nowMillis - lastTouchAt) < TOUCH_THROTTLE_MILLIS) {
            return;
        }
        Map<String, Object> dataMap = tokenSession.getDataMap();
        dataMap.put(KEY_LAST_ACTIVE, currentSessionTime().toString());
        dataMap.put(KEY_LAST_TOUCH_AT, nowMillis);
        tokenSession.update();
    }

    /** 枚举 Sa-Token 当前所有有效在线会话。 */
    public List<OnlineSession> listOnlineSessions() {
        List<OnlineSession> sessions = new ArrayList<>();
        for (String accessToken : scanActiveAccessTokens()) {
            Long userId = parseLoginId(StpUtil.getLoginIdByToken(accessToken));
            if (userId == null) {
                continue;
            }
            SaSession tokenSession = StpUtil.stpLogic.getTokenSessionByToken(accessToken, false);
            if (tokenSession == null) {
                continue;
            }
            String sessionId = resolveSessionId(tokenSession);
            if (sessionId == null) {
                continue;
            }
            String userAgent = tokenSession.getString(KEY_USER_AGENT);
            String browser = tokenSession.getString(KEY_BROWSER);
            if (!StringUtils.hasText(browser)) {
                browser = UserAgentParser.browser(userAgent);
            }
            String os = tokenSession.getString(KEY_OS);
            if (!StringUtils.hasText(os)) {
                os = UserAgentParser.os(userAgent);
            }
            sessions.add(new OnlineSession(
                    sessionId,
                    userId,
                    tokenSession.getString(KEY_USERNAME),
                    tokenSession.getString(KEY_NAME),
                    SessionTime.parse(tokenSession.getString(KEY_LOGIN_TIME)),
                    tokenSession.getString(KEY_IP),
                    browser,
                    os,
                    SessionTime.parse(tokenSession.getString(KEY_LAST_ACTIVE)),
                    resolveTokenVersion(tokenSession)));
        }
        return sessions;
    }

    /** 按会话标识强退单端会话并同步删除配对 Refresh Token（覆盖 Refresh 有效期）。 */
    public boolean forceLogout(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return false;
        }
        String trimmedSessionId = sessionId.trim();
        Long userId = resolveUserIdForSession(trimmedSessionId);
        if (userId == null) {
            return false;
        }
        return sessionMutex.withUserLock(userId, () -> {
            String indexedRefresh = SaManager.getSaTokenDao().get(sessionRefreshKey(trimmedSessionId));
            Set<String> accessTokens = new LinkedHashSet<>();
            String refreshToken = StringUtils.hasText(indexedRefresh) ? indexedRefresh.trim() : null;
            boolean hasLiveRefresh = false;

            if (refreshToken != null) {
                RefreshPair pair = getRefreshPair(refreshToken);
                if (parseRefreshTokenUserId(refreshToken) != null || pair != null) {
                    hasLiveRefresh = true;
                }
                if (pair != null && StringUtils.hasText(pair.accessToken())) {
                    accessTokens.add(pair.accessToken());
                }
            }

            for (String accessToken : scanActiveAccessTokens()) {
                if (StpUtil.getLoginIdByToken(accessToken) == null) {
                    continue;
                }
                SaSession tokenSession = StpUtil.stpLogic.getTokenSessionByToken(accessToken, false);
                if (tokenSession != null && trimmedSessionId.equals(resolveSessionId(tokenSession))) {
                    accessTokens.add(accessToken);
                    if (refreshToken == null) {
                        String paired = tokenSession.getString(KEY_REFRESH_TOKEN);
                        if (StringUtils.hasText(paired)) {
                            refreshToken = paired.trim();
                        }
                    }
                }
            }

            boolean kickedActiveAccess = false;
            for (String accessToken : accessTokens) {
                if (StpUtil.getLoginIdByToken(accessToken) != null) {
                    kickedActiveAccess = true;
                }
            }
            if (!hasLiveRefresh && !kickedActiveAccess) {
                if (refreshToken != null) {
                    SaManager.getSaTokenDao().delete(sessionRefreshKey(trimmedSessionId));
                }
                return false;
            }

            if (refreshToken != null) {
                deleteRefreshTokenAndPair(refreshToken);
            }
            SaManager.getSaTokenDao().delete(sessionRefreshKey(trimmedSessionId));
            for (String accessToken : accessTokens) {
                if (StpUtil.getLoginIdByToken(accessToken) != null) {
                    StpUtil.kickoutByTokenValue(accessToken);
                }
            }
            return true;
        });
    }

    private List<String> scanActiveAccessTokens() {
        String tokenPrefix = StpUtil.stpLogic.splicingKeyTokenValue("");
        List<String> keys = StpUtil.searchTokenValue("", 0, -1, false);
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>(keys.size());
        for (String key : keys) {
            String accessToken = extractToken(key, tokenPrefix);
            if (StringUtils.hasText(accessToken)) {
                tokens.add(accessToken);
            }
        }
        return tokens;
    }

    public static String resolveSessionId(SaSession tokenSession) {
        if (tokenSession == null) {
            return null;
        }
        String sessionId = tokenSession.getString(KEY_SESSION_ID);
        return StringUtils.hasText(sessionId) ? sessionId.trim() : null;
    }

    public static long resolveTokenVersion(SaSession tokenSession) {
        if (tokenSession == null) {
            return 0L;
        }
        Long version = parseLoginId(tokenSession.get(KEY_TOKEN_VERSION));
        return version == null ? 0L : version;
    }

    public void logout(String accessToken, String refreshToken) {
        String trimmedAccess = StringUtils.hasText(accessToken) ? accessToken.trim() : null;
        String trimmedRefresh = StringUtils.hasText(refreshToken) ? refreshToken.trim() : null;
        if (trimmedAccess == null && trimmedRefresh == null) {
            return;
        }

        Set<Long> lockUserIds = new LinkedHashSet<>();
        String prePairedRefresh = null;
        if (trimmedAccess != null) {
            Long accessUserId = parseLoginId(StpUtil.getLoginIdByToken(trimmedAccess));
            if (accessUserId != null) {
                lockUserIds.add(accessUserId);
            }
            SaSession ts = StpUtil.stpLogic.getTokenSessionByToken(trimmedAccess, false);
            if (ts != null) {
                String paired = ts.getString(KEY_REFRESH_TOKEN);
                if (StringUtils.hasText(paired)) {
                    prePairedRefresh = paired.trim();
                    Long pairedUserId = resolveUserIdForRefresh(prePairedRefresh);
                    if (pairedUserId != null) {
                        lockUserIds.add(pairedUserId);
                    }
                }
            }
        }
        if (trimmedRefresh != null) {
            Long refreshUserId = resolveUserIdForRefresh(trimmedRefresh);
            if (refreshUserId != null) {
                lockUserIds.add(refreshUserId);
            }
        }

        String resolvedPrePairedRefresh = prePairedRefresh;
        sessionMutex.withUserLocks(lockUserIds, () -> {
            Set<String> accessTokens = new LinkedHashSet<>();
            Set<String> refreshTokens = new LinkedHashSet<>();

            if (trimmedAccess != null) {
                accessTokens.add(trimmedAccess);
                SaSession ts = StpUtil.stpLogic.getTokenSessionByToken(trimmedAccess, false);
                if (ts != null) {
                    String pairedRefresh = ts.getString(KEY_REFRESH_TOKEN);
                    if (StringUtils.hasText(pairedRefresh)) {
                        refreshTokens.add(pairedRefresh.trim());
                    }
                }
            }
            if (resolvedPrePairedRefresh != null) {
                refreshTokens.add(resolvedPrePairedRefresh);
            }
            if (trimmedRefresh != null) {
                refreshTokens.add(trimmedRefresh);
            }
            for (String rt : List.copyOf(refreshTokens)) {
                RefreshPair pair = getRefreshPair(rt);
                if (pair != null && StringUtils.hasText(pair.accessToken())) {
                    accessTokens.add(pair.accessToken());
                }
            }

            for (String rt : refreshTokens) {
                deleteRefreshTokenAndPair(rt);
            }
            for (String token : accessTokens) {
                if (StpUtil.getLoginIdByToken(token) != null) {
                    StpUtil.logoutByTokenValue(token);
                }
            }
        });
    }

    public void invalidateAllForUser(Long userId) {
        if (userId == null) {
            return;
        }
        sessionMutex.withUserLock(userId, () -> {
            List<String> tempTokens = SaTempUtil.getTempTokenList(String.valueOf(userId));
            if (tempTokens != null && !tempTokens.isEmpty()) {
                for (String rt : List.copyOf(tempTokens)) {
                    deleteRefreshTokenAndPair(rt);
                }
            }
            StpUtil.logout(userId);
        });
    }

    public void disableUser(Long userId) {
        disableUser(userId, -1L);
    }

    public void disableUser(Long userId, long seconds) {
        if (userId != null && (seconds > 0 || seconds == -1L)) {
            sessionMutex.withUserLock(userId, () -> {
                if (seconds > 0 && isPermanentlyDisabled(userId)) {
                    return;
                }
                StpUtil.disable(userId, seconds);
            });
        }
    }

    public void enableUser(Long userId) {
        if (userId != null) {
            sessionMutex.withUserLock(userId, () -> StpUtil.untieDisable(userId));
        }
    }

    public static String normalizeSafeService(String service) {
        return StringUtils.hasText(service) ? service.trim() : DEFAULT_SAFE_SERVICE;
    }

    public String openSafe(String service, long timeoutSeconds) {
        String resolvedService = normalizeSafeService(service);
        long resolvedTimeout = timeoutSeconds > 0 ? timeoutSeconds : DEFAULT_SAFE_TIMEOUT_SECONDS;
        StpUtil.openSafe(resolvedService, resolvedTimeout);
        return resolvedService;
    }

    public boolean isSafe(String service) {
        return StpUtil.isSafe(normalizeSafeService(service));
    }

    public void checkSafe(String service) {
        StpUtil.checkSafe(normalizeSafeService(service));
    }

    public void deleteRefreshToken(String refreshToken) {
        if (!StringUtils.hasText(refreshToken)) {
            return;
        }
        String trimmed = refreshToken.trim();
        Long userId = resolveUserIdForRefresh(trimmed);
        if (userId != null) {
            sessionMutex.withUserLock(userId, () -> deleteRefreshTokenAndPair(trimmed));
        } else {
            deleteRefreshTokenAndPair(trimmed);
        }
    }

    public static void deleteRefreshTokenAndPair(String refreshToken) {
        if (!StringUtils.hasText(refreshToken)) {
            return;
        }
        String trimmed = refreshToken.trim();
        RefreshPair pair = readRefreshPair(trimmed);
        SaTempUtil.deleteToken(trimmed);
        SaManager.getSaTokenDao().delete(refreshPairKey(trimmed));
        if (pair != null && StringUtils.hasText(pair.sessionId())) {
            SaManager.getSaTokenDao().delete(sessionRefreshKey(pair.sessionId()));
        }
    }

    public static String refreshPairKey(String refreshToken) {
        return REFRESH_PAIR_PREFIX + refreshToken;
    }

    public static String sessionRefreshKey(String sessionId) {
        return SESSION_REFRESH_PREFIX + sessionId;
    }

    private SessionTime currentSessionTime() {
        return new SessionTime(LocalDateTime.now(clock));
    }

    private String loginAndGetToken(Long userId, SaLoginParameter loginParameter) {
        if (SaHolder.getContext().isValid()) {
            StpUtil.login(userId, loginParameter);
            return StpUtil.getTokenValue();
        }
        return StpUtil.stpLogic.createLoginSession(userId, loginParameter);
    }

    private static Long resolveAccessExpiresAtMillis(String accessToken, long nowMillis) {
        long accessTimeoutSeconds = StpUtil.stpLogic.getTokenTimeout(accessToken);
        if (accessTimeoutSeconds <= 0) {
            return null;
        }
        return nowMillis + accessTimeoutSeconds * 1000L;
    }

    private static boolean isActiveSharedAccessToken(
            RefreshPair pair,
            Long userId,
            long expectedTokenVersion,
            long nowMillis
    ) {
        String accessToken = pair.accessToken();
        if (!StringUtils.hasText(accessToken)) {
            return false;
        }
        if (pair.accessExpiresAtMillis() != null && nowMillis >= pair.accessExpiresAtMillis()) {
            return false;
        }
        Long accessLoginId = parseLoginId(StpUtil.getLoginIdByToken(accessToken));
        if (!Objects.equals(accessLoginId, userId)) {
            return false;
        }
        long remainingTtlSeconds = StpUtil.stpLogic.getTokenTimeout(accessToken);
        if (remainingTtlSeconds <= 0 && remainingTtlSeconds != -1L) {
            return false;
        }
        SaSession tokenSession = StpUtil.stpLogic.getTokenSessionByToken(accessToken, false);
        return tokenSession != null
                && !Boolean.TRUE.equals(tokenSession.get(KEY_ROTATED))
                && resolveTokenVersion(tokenSession) == expectedTokenVersion;
    }

    private void writeTokenSessionMetadata(TokenWriteContext ctx) {
        SessionPrincipal principal = ctx.principal();
        String userAgent = principal.userAgent() == null ? "" : principal.userAgent();
        String browser = UserAgentParser.browser(userAgent);
        String os = UserAgentParser.os(userAgent);
        SaSession tokenSession = StpUtil.getTokenSessionByToken(ctx.accessToken());
        Map<String, Object> dataMap = tokenSession.getDataMap();
        dataMap.put(KEY_SESSION_ID, ctx.sessionId());
        if (StringUtils.hasText(ctx.refreshToken())) {
            dataMap.put(KEY_REFRESH_TOKEN, ctx.refreshToken());
        }
        if (principal.username() != null) {
            dataMap.put(KEY_USERNAME, principal.username());
        }
        if (principal.name() != null) {
            dataMap.put(KEY_NAME, principal.name());
        }
        if (principal.ip() != null) {
            dataMap.put(KEY_IP, principal.ip());
        }
        dataMap.put(KEY_USER_AGENT, userAgent);
        dataMap.put(KEY_BROWSER, browser == null ? "Unknown" : browser);
        dataMap.put(KEY_OS, os == null ? "Unknown" : os);
        dataMap.put(KEY_LOGIN_TIME, ctx.loginTime());
        dataMap.put(KEY_LAST_ACTIVE, ctx.lastActive());
        dataMap.put(KEY_TOKEN_VERSION, principal.tokenVersion());
        tokenSession.update();
    }

    private void saveRefreshPair(TokenWriteContext ctx, long timeoutSeconds) {
        SessionPrincipal principal = ctx.principal();
        RefreshPair pair = new RefreshPair(
                ctx.accessToken(),
                ctx.sessionId(),
                principal.userId(),
                principal.username() == null ? "" : principal.username(),
                principal.name() == null ? "" : principal.name(),
                principal.ip() == null ? "" : principal.ip(),
                principal.userAgent() == null ? "" : principal.userAgent(),
                ctx.loginTime(),
                ctx.lastRefreshedAt(),
                principal.tokenVersion(),
                ctx.accessExpiresAtMillis());
        SaManager.getSaTokenDao().set(
                refreshPairKey(ctx.refreshToken()),
                OBJECT_MAPPER.writeValueAsString(pair),
                timeoutSeconds);
        if (StringUtils.hasText(ctx.sessionId())) {
            SaManager.getSaTokenDao().set(
                    sessionRefreshKey(ctx.sessionId()),
                    ctx.refreshToken(),
                    timeoutSeconds);
        }
    }

    private Long resolveUserIdForRefresh(String refreshToken) {
        Long userId = parseRefreshTokenUserId(refreshToken);
        if (userId != null) {
            return userId;
        }
        RefreshPair pair = readRefreshPair(refreshToken);
        return pair == null ? null : pair.userId();
    }

    private Long resolveUserIdForSession(String sessionId) {
        String indexedRefresh = SaManager.getSaTokenDao().get(sessionRefreshKey(sessionId));
        if (StringUtils.hasText(indexedRefresh)) {
            Long userId = resolveUserIdForRefresh(indexedRefresh.trim());
            if (userId != null) {
                return userId;
            }
        }
        for (String accessToken : scanActiveAccessTokens()) {
            Long loginId = parseLoginId(StpUtil.getLoginIdByToken(accessToken));
            if (loginId == null) {
                continue;
            }
            SaSession tokenSession = StpUtil.stpLogic.getTokenSessionByToken(accessToken, false);
            if (tokenSession != null && sessionId.equals(resolveSessionId(tokenSession))) {
                return loginId;
            }
        }
        return null;
    }

    private RefreshPair getRefreshPair(String refreshToken) {
        return readRefreshPair(refreshToken);
    }

    private static RefreshPair readRefreshPair(String refreshToken) {
        if (!StringUtils.hasText(refreshToken)) {
            return null;
        }
        String pairKey = refreshPairKey(refreshToken.trim());
        String json = SaManager.getSaTokenDao().get(pairKey);
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readValue(json, RefreshPair.class);
        } catch (JacksonException e) {
            log.warn("Corrupt refresh pair JSON encountered, discarding entry: {}", e.getMessage());
            SaManager.getSaTokenDao().delete(pairKey);
            return null;
        } catch (RuntimeException e) {
            log.warn("Unexpected failure reading refresh pair JSON, discarding entry", e);
            SaManager.getSaTokenDao().delete(pairKey);
            return null;
        }
    }

    private static String extractToken(String key, String prefix) {
        if (!StringUtils.hasText(key)) {
            return null;
        }
        return key.startsWith(prefix) ? key.substring(prefix.length()) : key;
    }

    public static Long parseLoginId(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
