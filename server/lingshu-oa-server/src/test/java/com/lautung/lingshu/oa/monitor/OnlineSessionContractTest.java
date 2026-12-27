package com.lautung.lingshu.oa.monitor;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.InMemoryRedisTemplate;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 在线用户与会话强退的 HTTP 合同（#353 切至 Sa-Token 原生能力）：登录登记、最后活跃节流、
 * 失效口径、单会话强退（同步作废配对 Refresh Token）、临时封禁/解封、当前会话标记、
 * /info sessionId、按钮点与种子授予。
 *
 * <p>用真迁移 + 真种子起库；Redis 是测试内存实现，能观察 Sa-Token 原生键与 TTL。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_online_contract;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class OnlineSessionContractTest {

    private static final String CHROME_WINDOWS =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/120.0.0.0 Safari/537.36";
    private static final String SAFARI_MAC =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) "
                    + "Version/17.0 Safari/605.1.15";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final long READ_ONLY_ROLE_ID = 801L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private TokenSessionService tokenSessionService;

    @Autowired
    private RedisTemplate<String, String> redisTemplate;

    @BeforeEach
    void resetSessionsAndUsers() {
        redis().clear();
        ContractFixtures.resetSeededUsers(jdbcTemplate);
        ContractFixtures.deleteAdHocRole(jdbcTemplate, READ_ONLY_ROLE_ID);
    }

    @AfterEach
    void restoreSeededUsers() {
        ContractFixtures.resetSeededUsers(jdbcTemplate);
        ContractFixtures.deleteAdHocRole(jdbcTemplate, READ_ONLY_ROLE_ID);
    }

    @Test
    void aSuccessfulLoginRegistersNativeTokenSessionAndSevenDayRefreshPair() throws Exception {
        LoginTokens tokens = login("admin", "111111", "203.0.113.40", CHROME_WINDOWS);
        String tokenKey = StpUtil.stpLogic.splicingKeyTokenValue(tokens.accessToken());
        String tokenSessionKey = StpUtil.stpLogic.splicingKeyTokenSession(tokens.accessToken());
        String refreshPairKey = TokenSessionService.refreshPairKey(tokens.refreshToken());

        assertTrue(redis().hasKey(tokenKey), "login must write native Sa-Token access key");
        assertTrue(redis().hasKey(tokenSessionKey), "login must write native Sa-Token token-session");
        assertTrue(redis().hasKey("token:temp-token:" + tokens.refreshToken()),
                "login must write native SaTempUtil refresh token key");
        assertTrue(redis().hasKey(refreshPairKey), "login must write refresh pair binding");

        SaSession tokenSession = StpUtil.getTokenSessionByToken(tokens.accessToken());
        assertEquals(tokens.sessionId(), tokenSession.getString(TokenSessionService.KEY_SESSION_ID));
        assertEquals("admin", tokenSession.getString(TokenSessionService.KEY_USERNAME));
        assertEquals("管理员", tokenSession.getString(TokenSessionService.KEY_NAME));
        assertEquals("203.0.113.40", tokenSession.getString(TokenSessionService.KEY_IP));
        assertEquals("Chrome", tokenSession.getString(TokenSessionService.KEY_BROWSER));
        assertEquals("Windows", tokenSession.getString(TokenSessionService.KEY_OS));
        assertTrue(tokenSession.getString(TokenSessionService.KEY_LOGIN_TIME)
                .matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"));
        assertEquals(
                tokenSession.getString(TokenSessionService.KEY_LOGIN_TIME),
                tokenSession.getString(TokenSessionService.KEY_LAST_ACTIVE));
        assertNull(tokenSession.get(TokenSessionService.KEY_LAST_TOUCH_AT),
                "login itself must not record lastTouchAt before an authenticated request");

        Duration accessTtl = redis().ttl(tokenSessionKey);
        assertTrue(accessTtl != null && accessTtl.toMillis() > Duration.ofMinutes(110).toMillis(),
                "access token session TTL must be ~2h, was " + accessTtl);
        Duration refreshTtl = redis().ttl(refreshPairKey);
        assertTrue(refreshTtl != null && refreshTtl.toMillis() > Duration.ofDays(6).toMillis(),
                "refresh pair TTL must be 7 days, was " + refreshTtl);
        assertTrue(refreshTtl.toMillis() <= Duration.ofDays(7).toMillis());
    }

    @Test
    void lastActiveIsThrottledAndTouchDoesNotRenewTokenSessionTtl() throws Exception {
        LoginTokens tokens = login("admin", "111111", "203.0.113.41", CHROME_WINDOWS);
        String tokenSessionKey = StpUtil.stpLogic.splicingKeyTokenSession(tokens.accessToken());
        SaSession tokenSession = StpUtil.getTokenSessionByToken(tokens.accessToken());
        tokenSession.set(TokenSessionService.KEY_LAST_ACTIVE, "2000-01-01 00:00:00");
        Duration ttlBefore = redis().ttl(tokenSessionKey);

        mockMvc.perform(get("/admin/system/index/info").header("token", tokens.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        SaSession refreshedSession = StpUtil.getTokenSessionByToken(tokens.accessToken());
        String afterFirstRequest = refreshedSession.getString(TokenSessionService.KEY_LAST_ACTIVE);
        assertNotEquals("2000-01-01 00:00:00", afterFirstRequest,
                "the first request inside the window must refresh lastActive");
        assertNotNull(refreshedSession.get(TokenSessionService.KEY_LAST_TOUCH_AT),
                "first authenticated request must stamp lastTouchAt");
        Duration ttlAfter = redis().ttl(tokenSessionKey);
        assertTrue(ttlAfter != null && ttlAfter.toMillis() <= ttlBefore.toMillis(),
                "touch must not renew the token-session TTL");

        // 同一个 60 秒窗口内的第二次请求命中节流，不覆盖 lastActive。
        refreshedSession.set(TokenSessionService.KEY_LAST_ACTIVE, "2000-01-01 00:00:00");
        mockMvc.perform(get("/admin/system/index/info").header("token", tokens.accessToken()))
                .andExpect(status().isOk());
        assertEquals("2000-01-01 00:00:00",
                StpUtil.getTokenSessionByToken(tokens.accessToken()).getString(TokenSessionService.KEY_LAST_ACTIVE));
    }

    @Test
    void invalidationDisableAndDeleteHideOrRetireOnlineSessions() throws Exception {
        String adminToken = login("admin", "111111", "203.0.113.10", CHROME_WINDOWS).accessToken();
        LoginTokens user = login("user", "111111", "203.0.113.20", SAFARI_MAC);

        mockMvc.perform(get("/admin/monitor/online/1/10").header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[*].sessionId",
                        org.hamcrest.Matchers.hasItem(user.sessionId())))
                .andExpect(jsonPath("$.data.records[*].username",
                        org.hamcrest.Matchers.hasItem("user")));

        // 改密/全端作废：立即清除该用户在线会话与双令牌。
        tokenSessionService.invalidateAllForUser(2L);
        mockMvc.perform(get("/admin/monitor/online/1/10").header("token", adminToken))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/system/index/info").header("token", user.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + user.refreshToken() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));

        // 停用：用户行 status=0 时，读侧过滤仍不展示，且不提前删键。
        LoginTokens userAgain = login("user", "111111", "203.0.113.20", SAFARI_MAC);
        String userTokenKey = StpUtil.stpLogic.splicingKeyTokenValue(userAgain.accessToken());
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 2");
        mockMvc.perform(get("/admin/monitor/online/1/10").header("token", adminToken))
                .andExpect(jsonPath("$.data.total").value(1));
        assertTrue(redis().hasKey(userTokenKey));

        // 已删：软删行不再出现，键仍留给生命周期/TTL 收尾。
        jdbcTemplate.update("UPDATE sys_user SET status = 1, is_deleted = 1 WHERE id = 2");
        mockMvc.perform(get("/admin/monitor/online/1/10").header("token", adminToken))
                .andExpect(jsonPath("$.data.total").value(1));
        assertTrue(redis().hasKey(userTokenKey));

        // 版本推进：库里 token_version 领先于会话携带版本时，读侧过滤也不展示该会话。
        jdbcTemplate.update("UPDATE sys_user SET status = 1, is_deleted = 0, token_version = 1 WHERE id = 2");
        mockMvc.perform(get("/admin/monitor/online/1/10").header("token", adminToken))
                .andExpect(jsonPath("$.data.total").value(1));
        assertTrue(redis().hasKey(userTokenKey));
    }

    @Test
    void theListShapeSortsLoginTimeDescAndMarksTheCurrentSession() throws Exception {
        LoginTokens admin = login("admin", "111111", "203.0.113.11", CHROME_WINDOWS);
        LoginTokens user = login("user", "111111", "203.0.113.21", SAFARI_MAC);
        StpUtil.getTokenSessionByToken(user.accessToken())
                .set(TokenSessionService.KEY_LOGIN_TIME, "2000-01-01 00:00:00");

        mockMvc.perform(get("/admin/monitor/online/1/10").header("token", admin.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.current").value(1))
                .andExpect(jsonPath("$.data.size").value(10))
                .andExpect(jsonPath("$.data.records[0].sessionId").value(admin.sessionId()))
                .andExpect(jsonPath("$.data.records[0].current").value(true))
                .andExpect(jsonPath("$.data.records[0].username").value("admin"))
                .andExpect(jsonPath("$.data.records[0].name").value("管理员"))
                .andExpect(jsonPath("$.data.records[0].ip").value("203.0.113.11"))
                .andExpect(jsonPath("$.data.records[0].browser").value("Chrome"))
                .andExpect(jsonPath("$.data.records[0].os").value("Windows"))
                .andExpect(jsonPath("$.data.records[0].loginTime").isNotEmpty())
                .andExpect(jsonPath("$.data.records[0].lastActive").isNotEmpty())
                .andExpect(jsonPath("$.data.records[1].sessionId").value(user.sessionId()))
                .andExpect(jsonPath("$.data.records[1].current").value(false))
                .andExpect(jsonPath("$.data.records[1].browser").value("Safari"))
                .andExpect(jsonPath("$.data.records[1].os").value("macOS"));

        // username 包含匹配、时间范围与内存分页。
        mockMvc.perform(get("/admin/monitor/online/1/10")
                        .param("username", "us")
                        .header("token", admin.accessToken()))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].username").value("user"));
        mockMvc.perform(get("/admin/monitor/online/1/10")
                        .param("beginTime", "2999-01-01 00:00:00")
                        .header("token", admin.accessToken()))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/monitor/online/1/10")
                        .param("endTime", "2001-01-01 00:00:00")
                        .header("token", admin.accessToken()))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].username").value("user"));
        // 形状不合法的边界按未提供处理（#245）：不放大成整页失败，也不悄悄改日。
        mockMvc.perform(get("/admin/monitor/online/1/10")
                        .param("beginTime", "not-a-time")
                        .header("token", admin.accessToken()))
                .andExpect(jsonPath("$.data.total").value(2));
        // 2026-02-30 若被 SMART resolver 改成 02-28，会把 user 的 2000 年登录行过滤掉。
        mockMvc.perform(get("/admin/monitor/online/1/10")
                        .param("beginTime", "2026-02-30 00:00:00")
                        .header("token", admin.accessToken()))
                .andExpect(jsonPath("$.data.total").value(2));
        mockMvc.perform(get("/admin/monitor/online/1/1").header("token", admin.accessToken()))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.size").value(1));
    }

    @Test
    void forceLogoutRevokesOnlyTheChosenSessionAndItsPairedRefreshToken() throws Exception {
        LoginTokens first = login("admin", "111111", "203.0.113.12", CHROME_WINDOWS);
        LoginTokens second = login("admin", "111111", "203.0.113.13", CHROME_WINDOWS);

        mockMvc.perform(post("/admin/monitor/online/{sessionId}/forceLogout", first.sessionId())
                        .header("token", second.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertEquals(NotLoginException.KICK_OUT,
                StpUtil.stpLogic.getLoginIdNotHandle(first.accessToken()),
                "force logout must kick out the chosen Access Token");
        assertFalse(redis().hasKey("token:temp-token:" + first.refreshToken()),
                "force logout must synchronously delete the paired Refresh Token");
        assertFalse(redis().hasKey(TokenSessionService.refreshPairKey(first.refreshToken())));

        // 被强退的 Access Token 与配对 Refresh Token 都立即失效。
        mockMvc.perform(get("/admin/system/index/info").header("token", first.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + first.refreshToken() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));

        // 另一端保持在线且可正常续期；续期签发新 Access Token 并作废旧 Access Token。
        mockMvc.perform(get("/admin/system/index/info").header("token", second.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        String refreshBody = mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + second.refreshToken() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String refreshedSecondToken = OBJECT_MAPPER.readTree(refreshBody).path("data").path("token").asString();

        mockMvc.perform(post("/admin/monitor/online/{sessionId}/forceLogout", "no-such-session")
                        .header("token", refreshedSecondToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("会话不存在"));
    }

    @Test
    void forceLogoutStillRevokesRefreshTokenAfterAccessTokenExpires() throws Exception {
        LoginTokens admin = login("admin", "111111", "203.0.113.10", CHROME_WINDOWS);
        LoginTokens target = login("user", "111111", "203.0.113.22", SAFARI_MAC);
        authTokens.expireAccessToken(target.accessToken());

        mockMvc.perform(post("/admin/monitor/online/{sessionId}/forceLogout", target.sessionId())
                        .header("token", admin.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertFalse(redis().hasKey("token:temp-token:" + target.refreshToken()));
        assertFalse(redis().hasKey(TokenSessionService.refreshPairKey(target.refreshToken())));
        assertFalse(redis().hasKey(TokenSessionService.sessionRefreshKey(target.sessionId())));

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + target.refreshToken() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));

        mockMvc.perform(post("/admin/monitor/online/{sessionId}/forceLogout", target.sessionId())
                        .header("token", admin.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("会话不存在"));
    }

    @Test
    void temporaryBanRejectsLoginRefreshAndActiveAccessTokenAndUntieRestoresAccess() throws Exception {
        String adminToken = login("admin", "111111", "203.0.113.10", CHROME_WINDOWS).accessToken();
        LoginTokens user = login("user", "111111", "203.0.113.25", SAFARI_MAC);

        mockMvc.perform(get("/admin/monitor/online/1/10").header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[*].sessionId",
                        org.hamcrest.Matchers.hasItem(user.sessionId())));

        tokenSessionService.disableUser(2L, 300);

        mockMvc.perform(get("/admin/monitor/online/1/10").header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[*].sessionId",
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem(user.sessionId()))));
        mockMvc.perform(get("/admin/system/index/info").header("token", user.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + user.refreshToken() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));
        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"user\",\"password\":\"111111\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));

        tokenSessionService.enableUser(2L);

        mockMvc.perform(get("/admin/monitor/online/1/10").header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[*].sessionId",
                        org.hamcrest.Matchers.hasItem(user.sessionId())));
        mockMvc.perform(get("/admin/system/index/info").header("token", user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + user.refreshToken() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        login("user", "111111", "203.0.113.25", SAFARI_MAC);
    }

    @Test
    void forcingOutYourOwnSessionMakesTheNextRequest208() throws Exception {
        LoginTokens own = login("admin", "111111", "203.0.113.14", CHROME_WINDOWS);

        mockMvc.perform(post("/admin/monitor/online/{sessionId}/forceLogout", own.sessionId())
                        .header("token", own.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/system/index/info").header("token", own.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + own.refreshToken() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    void infoCarriesTheCurrentSessionId() throws Exception {
        LoginTokens tokens = login("admin", "111111", "203.0.113.15", CHROME_WINDOWS);

        mockMvc.perform(get("/admin/system/index/info").header("token", tokens.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionId").value(tokens.sessionId()))
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.permissions").isArray())
                .andExpect(jsonPath("$.data.menus").isArray());
    }

    @Test
    void logoutAlsoInvalidatesBothAccessAndPairedRefreshTokens() throws Exception {
        LoginTokens tokens = login("admin", "111111", "203.0.113.16", CHROME_WINDOWS);

        mockMvc.perform(post("/admin/system/index/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("token", tokens.accessToken())
                        .content("{\"refreshToken\":\"" + tokens.refreshToken() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertFalse(redis().hasKey(StpUtil.stpLogic.splicingKeyTokenValue(tokens.accessToken())));
        assertFalse(redis().hasKey("token:temp-token:" + tokens.refreshToken()));
        assertFalse(redis().hasKey(TokenSessionService.refreshPairKey(tokens.refreshToken())));

        mockMvc.perform(get("/admin/system/index/info").header("token", tokens.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + tokens.refreshToken() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    void theOnlineEndpointsRequireThePageAndTheForceLogoutButtonPoint() throws Exception {
        LoginTokens roleless = login("user", "111111", "203.0.113.17", CHROME_WINDOWS);

        mockMvc.perform(get("/admin/monitor/online/1/10").header("token", roleless.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/monitor/online/{sessionId}/forceLogout", "anything")
                        .header("token", roleless.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 只授页面、不授按钮点：读放行，强退仍是 205。
        Integer pageId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = '/monitor/online' AND type = 1 AND is_deleted = 0",
                Integer.class);
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, is_deleted) "
                + "VALUES (?, '在线监控只读', 'online_readonly', 0)", READ_ONLY_ROLE_ID);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                READ_ONLY_ROLE_ID, pageId);
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, 2, 0)",
                READ_ONLY_ROLE_ID);
        redis().clear();
        LoginTokens pageOnly = login("user", "111111", "203.0.113.18", CHROME_WINDOWS);

        mockMvc.perform(get("/admin/monitor/online/1/10").header("token", pageOnly.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(post("/admin/monitor/online/{sessionId}/forceLogout", "anything")
                        .header("token", pageOnly.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    private LoginTokens login(String username, String password, String ip, String userAgent) throws Exception {
        String body = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Forwarded-For", ip)
                        .header("User-Agent", userAgent)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode data = OBJECT_MAPPER.readTree(body).path("data");
        String accessToken = data.path("token").asString("");
        String refreshToken = data.path("refreshToken").asString("");
        String sessionId = authTokens.sessionIdOf(accessToken);
        return new LoginTokens(accessToken, refreshToken, sessionId);
    }

    private InMemoryRedisTemplate redis() {
        return (InMemoryRedisTemplate) redisTemplate;
    }

    private record LoginTokens(String accessToken, String refreshToken, String sessionId) {
    }
}
