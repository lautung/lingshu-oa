package com.lautung.lingshu.oa.auth;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.security.password.PasswordCodec;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.support.InMemoryRedisTemplate;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_login_contract;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql("/auth-contract-schema.sql")
public class LoginAuthContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SysUserService sysUserService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordCodec passwordCodec;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private MutableLoginClock loginClock;

    @Autowired
    private RedisTemplate<String, String> redisTemplate;

    @Autowired
    private TokenSessionService tokenSessionService;

    @BeforeEach
    public void resetLoginClock() {
        loginClock.useSystemTime();
        ((InMemoryRedisTemplate) redisTemplate).clear();
    }

    @AfterEach
    public void removeContractUser() {
        jdbcTemplate.update("DELETE FROM sys_login_log WHERE username IN (?, ?, ?, ?)",
                "new-contract-user", "lock-contract-user", "reset-contract-user", "blank-contract-user");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username IN (?, ?, ?, ?) OR id >= 1000",
                "new-contract-user", "lock-contract-user", "reset-contract-user", "blank-contract-user");
    }

    @Test
    public void correctUsernameAndPasswordReturnToken() throws Exception {
        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.configMenus").doesNotExist())
                .andExpect(jsonPath("$.data.buttons").doesNotExist());
    }

    @Test
    public void loginReturnsAccessAndRefreshTokens() throws Exception {
        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty());
    }

    @Test
    public void aBlankUsernameIsRejectedWithTheFieldMessage() throws Exception {
        mockMvc.perform(post("/admin/system/index/login")
                        .header("X-Forwarded-For", "203.0.113.30")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"111111\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("用户名不能为空"));
    }

    @Test
    public void aBlankPasswordIsRejectedWithTheFieldMessage() throws Exception {
        mockMvc.perform(post("/admin/system/index/login")
                        .header("X-Forwarded-For", "203.0.113.30")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("密码不能为空"));
    }

    @Test
    public void bothBlankFieldsAreJoinedInFieldOrder() throws Exception {
        mockMvc.perform(post("/admin/system/index/login")
                        .header("X-Forwarded-For", "203.0.113.30")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("密码不能为空；用户名不能为空"));
    }

    @Test
    public void anUnreadableLoginBodyIsRejectedAsInvalidInput() throws Exception {
        mockMvc.perform(post("/admin/system/index/login")
                        .header("X-Forwarded-For", "203.0.113.30")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("请输入用户名和密码"));
    }

    @Test
    public void blankPasswordsDoNotCountTowardsTheAccountLock() throws Exception {
        String adminToken = loginToken("admin", "111111");
        saveContractUser(adminToken, "blank-contract-user", "111111");
        String source = "203.0.113.32";

        for (int attempt = 1; attempt <= 12; attempt += 1) {
            mockMvc.perform(post("/admin/system/index/login")
                            .header("X-Forwarded-For", source)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"blank-contract-user\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value(208))
                    .andExpect(jsonPath("$.message").value("密码不能为空"));
        }

        // Without the input check these twelve would lock the account long before the password.
        assertLoginCode("blank-contract-user", "111111", source, 200);
    }

    @Test
    public void successfulLoginUpgradesLegacyMd5PasswordToBcrypt() throws Exception {
        String legacyHash = "96e79218965eb72c92a549dd5a330112";
        jdbcTemplate.update("UPDATE sys_user SET password = ? WHERE id = 1", legacyHash);
        long versionBefore = sysUserService.getById(1L).tokenVersionOrDefault();

        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        SysUser upgraded = sysUserService.getById(1L);
        String upgradedPassword = upgraded.getPassword();
        org.junit.jupiter.api.Assertions.assertTrue(upgradedPassword.startsWith("$2"));
        org.junit.jupiter.api.Assertions.assertTrue(passwordCodec.matches("111111", upgradedPassword));
        assertEquals(versionBefore, upgraded.tokenVersionOrDefault());
    }

    @Test
    public void failedLoginDoesNotUpgradeLegacyMd5Password() throws Exception {
        String legacyHash = "96e79218965eb72c92a549dd5a330112";
        jdbcTemplate.update("UPDATE sys_user SET password = ? WHERE id = 1", legacyHash);

        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));

        assertEquals(legacyHash, sysUserService.getById(1L).getPassword());
    }

    @Test
    public void newlySavedAndChangedPasswordsAreStoredAsBcrypt() throws Exception {
        String token = loginToken("admin", "111111");

        mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new-contract-user\",\"password\":\"first-secret\","
                                + "\"name\":\"新用户\",\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        SysUser createdUser = sysUserService.getUserByUserName("new-contract-user");
        String createdHash = createdUser.getPassword();
        org.junit.jupiter.api.Assertions.assertTrue(createdHash.startsWith("$2"));
        org.junit.jupiter.api.Assertions.assertTrue(passwordCodec.matches("first-secret", createdHash));

        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + createdUser.getId() + ",\"password\":\"changed-secret\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        String changedHash = sysUserService.getById(createdUser.getId()).getPassword();
        org.junit.jupiter.api.Assertions.assertTrue(changedHash.startsWith("$2"));
        org.junit.jupiter.api.Assertions.assertTrue(passwordCodec.matches("changed-secret", changedHash));
    }

    @Test
    public void changingThePasswordRetiresEverySessionIssuedBeforeIt() throws Exception {
        String adminToken = loginToken("admin", "111111");
        saveContractUser(adminToken, "reset-contract-user", "111111");
        Long userId = sysUserService.getUserByUserName("reset-contract-user").getId();
        String oldLogin = loginBody("reset-contract-user", "111111", "203.0.113.21");
        String oldAccessToken = JsonPath.read(oldLogin, "$.data.token");
        String oldRefreshToken = JsonPath.read(oldLogin, "$.data.refreshToken");

        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + userId + ",\"username\":\"reset-contract-user\","
                                + "\"name\":\"改密测试用户\",\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // An edit that leaves the password alone is not a credential change.
        mockMvc.perform(get("/admin/system/index/info").header("token", oldAccessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + userId + ",\"username\":\"reset-contract-user\","
                                + "\"name\":\"改密测试用户\",\"status\":1,\"password\":\"222222\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/system/index/info").header("token", oldAccessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        assertRefreshRejected(oldRefreshToken);

        // Only the changed user's sessions retire; the admin that made the change stays in.
        mockMvc.perform(get("/admin/system/index/info").header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        String freshLogin = loginBody("reset-contract-user", "222222", "203.0.113.21");
        String freshAccessToken = JsonPath.read(freshLogin, "$.data.token");
        mockMvc.perform(get("/admin/system/index/info").header("token", freshAccessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    public void infoReturnsCurrentUserIdMatchingTheLoggedInUser() throws Exception {
        SysUser admin = sysUserService.getUserByUserName("admin");
        String adminToken = loginToken("admin", "111111");
        mockMvc.perform(get("/admin/system/index/info").header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.userId").value(admin.getId()));

        SysUser user = sysUserService.getUserByUserName("user");
        String userToken = loginToken("user", "111111");
        mockMvc.perform(get("/admin/system/index/info").header("token", userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.userId").value(user.getId()));
    }

    @Test
    public void refreshRenewsAccessWithoutExtendingRefreshLifetimeAndAccessTokenCannotRefresh() throws Exception {
        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String accessToken = JsonPath.read(loginBody, "$.data.token");
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        String refreshedBody = mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String nextRefreshToken = JsonPath.read(refreshedBody, "$.data.refreshToken");
        String refreshedAccessToken = JsonPath.read(refreshedBody, "$.data.token");
        assertEquals(refreshToken, nextRefreshToken);

        mockMvc.perform(get("/admin/system/index/info").header("token", refreshedAccessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.name").value("管理员"));

        mockMvc.perform(get("/admin/system/index/info")
                        .header("token", refreshToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + accessToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    public void concurrentRefreshRequestsOnlySucceedOnceAndKeepTheWinningAccessTokenValid() throws Exception {
        String loginBody = loginAndReturnBody();
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        int threads = 6;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<String> mintedAccessTokens = new CopyOnWriteArrayList<>();
        AtomicInteger rejectedCount = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        var result = mockMvc.perform(post("/admin/system/index/refresh")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                                .andReturn()
                                .getResponse();
                        String body = result.getContentAsString();
                        int code = JsonPath.<Integer>read(body, "$.code");
                        if (result.getStatus() == 200 && code == 200) {
                            mintedAccessTokens.add(JsonPath.read(body, "$.data.token"));
                        } else if (result.getStatus() == 401 && code == 208) {
                            rejectedCount.incrementAndGet();
                        } else {
                            throw new AssertionError("Unexpected refresh response: status="
                                    + result.getStatus() + ", body=" + body);
                        }
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    } finally {
                        done.countDown();
                    }
                });
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            assertTrue(done.await(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        assertEquals(threads, mintedAccessTokens.size(),
                "concurrent refresh waiters must share the single refreshed token");
        assertEquals(0, rejectedCount.get());
        assertEquals(1, java.util.Set.copyOf(mintedAccessTokens).size(),
                "all concurrent refresh responses must return the exact same access token");

        mockMvc.perform(get("/admin/system/index/info")
                        .header("token", mintedAccessTokens.get(0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    public void logoutRevokesTheAccessAndRefreshTokensIssuedByThatLogin() throws Exception {
        String loginBody = loginAndReturnBody();
        String accessToken = JsonPath.read(loginBody, "$.data.token");
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        mockMvc.perform(post("/admin/system/index/logout").header("token", accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/system/index/info").header("token", accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    public void logoutOnlyRevokesTheLoginThatTurnedItsCredentialsIn() throws Exception {
        String firstLogin = loginAndReturnBody();
        String secondLogin = loginAndReturnBody();
        String firstAccessToken = JsonPath.read(firstLogin, "$.data.token");
        String secondAccessToken = JsonPath.read(secondLogin, "$.data.token");
        String secondRefreshToken = JsonPath.read(secondLogin, "$.data.refreshToken");

        mockMvc.perform(post("/admin/system/index/logout").header("token", firstAccessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/system/index/info").header("token", secondAccessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + secondRefreshToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    public void refreshedAccessTokenStillBelongsToTheLogoutSession() throws Exception {
        String loginBody = loginAndReturnBody();
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");
        String refreshedBody = mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String refreshedAccessToken = JsonPath.read(refreshedBody, "$.data.token");

        mockMvc.perform(post("/admin/system/index/logout").header("token", refreshedAccessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/system/index/info").header("token", refreshedAccessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    public void logoutStillRevokesTheSessionWhenTheAccessTokenHasExpired() throws Exception {
        String loginBody = loginAndReturnBody();
        String accessToken = JsonPath.read(loginBody, "$.data.token");
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");
        authTokens.expireAccessToken(accessToken);

        mockMvc.perform(post("/admin/system/index/logout")
                        .header("token", accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    public void malformedExpiredWrongTypeAndMissingUserRefreshTokensAreRejected() throws Exception {
        String loginBody = loginAndReturnBody();
        String accessToken = JsonPath.read(loginBody, "$.data.token");
        String missingUserRefresh = authTokens.expiredRefreshToken(999_999L);

        assertRefreshRejected("not-a-token");
        assertRefreshRejected(authTokens.expiredRefreshToken(1L));
        assertRefreshRejected(accessToken);
        assertRefreshRejected(missingUserRefresh);

        mockMvc.perform(get("/admin/system/index/info").header("token", "unknown-or-tampered-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    public void corruptRefreshPairJsonReturns401InvalidTokenInsteadOfGlobalFallback() throws Exception {
        String loginBody = loginAndReturnBody();
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");
        String pairKey = TokenSessionService.refreshPairKey(refreshToken);
        cn.dev33.satoken.SaManager.getSaTokenDao().set(pairKey, "{corrupt-json", 3600);

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.data.reason").value("INVALID_TOKEN"));

        org.junit.jupiter.api.Assertions.assertNull(cn.dev33.satoken.SaManager.getSaTokenDao().get(pairKey));
    }

    @Test
    public void missingBlankAndAbsentRefreshTokensAreRejectedAsAuthenticationFailure() throws Exception {
        // #155：refresh 的失败语义是认证失败，与过滤器的 401+208 同族；缺字段、空白与
        // 完全没有请求体落同一分支，不再取决于 readRefreshToken 对空值的实现细节。
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("认证失败"));

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("认证失败"));

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"   \"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("认证失败"));

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("认证失败"));

        // 畸形 JSON 是形状错误不是凭证缺失：仍按 ADR 0033 全局规则走 200+201，与上面的分界钉在这里。
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("请求体格式无效"));
    }

    @Test
    public void disabledUserCannotRecognizeAnAlreadyIssuedAccessToken() throws Exception {
        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String accessToken = JsonPath.read(loginBody, "$.data.token");

        sysUserService.updateStatus(1L, 0);

        mockMvc.perform(get("/admin/system/index/info")
                        .header("token", accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));
    }

    @Test
    public void disabledUserCannotRefreshAnAlreadyIssuedRefreshToken() throws Exception {
        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        sysUserService.updateStatus(1L, 0);

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));
    }

    @Test
    public void nonOneAccountStatusIsTreatedAsDisabledForLoginAndRefresh() throws Exception {
        String loginBody = loginAndReturnBody();
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        jdbcTemplate.update("UPDATE sys_user SET status = 2 WHERE id = 1");

        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"111111\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));

        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));
    }

    @Test
    public void reEnablingDisabledUserDoesNotResurrectPreDisableTokens() throws Exception {
        String loginBody = loginAndReturnBody();
        String preDisableAccessToken = JsonPath.read(loginBody, "$.data.token");
        String preDisableRefreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        sysUserService.updateStatus(1L, 0);
        mockMvc.perform(get("/admin/system/index/info").header("token", preDisableAccessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + preDisableRefreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));

        sysUserService.updateStatus(1L, 1);

        mockMvc.perform(get("/admin/system/index/info").header("token", preDisableAccessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        assertRefreshRejected(preDisableRefreshToken);

        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").isNotEmpty());
    }

    @Test
    public void repeatedEnableStatusUpdateDoesNotInvalidateActiveSessions() throws Exception {
        String loginBody = loginAndReturnBody();
        String accessToken = JsonPath.read(loginBody, "$.data.token");
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        sysUserService.updateStatus(1L, 1);

        mockMvc.perform(get("/admin/system/index/info").header("token", accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").isNotEmpty());
    }

    @Test
    public void softDeletedUserTokensAreImmediatelyInvalidated() throws Exception {
        SysUser user = new SysUser();
        user.setUsername("new-contract-user");
        user.setPassword(passwordCodec.encode("111111"));
        user.setName("待删用户");
        user.setStatus(1);
        sysUserService.save(user);

        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new-contract-user\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String accessToken = JsonPath.read(loginBody, "$.data.token");
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        mockMvc.perform(get("/admin/system/index/info").header("token", accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertTrue(sysUserService.removeById(user.getId()));

        mockMvc.perform(get("/admin/system/index/info").header("token", accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        assertRefreshRejected(refreshToken);
    }

    @Test
    public void temporaryBanAndUnbanEndpointsAreOrthogonalToStatusAndSyncSaToken() throws Exception {
        String adminToken = loginToken("admin", "111111");
        saveContractUser(adminToken, "new-contract-user", "111111");
        SysUser target = sysUserService.getUserByUserName("new-contract-user");

        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new-contract-user\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String accessToken = JsonPath.read(loginBody, "$.data.token");
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        // 管理员自己不能封禁自己。
        mockMvc.perform(post("/admin/system/sysUser/1/ban")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seconds\":600}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("不能封禁当前登录用户"));

        // 无效时长被 DTO @Valid 拒绝。
        mockMvc.perform(post("/admin/system/sysUser/{id}/ban", target.getId())
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seconds\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("封禁时长必须大于 0 秒"));

        // 临时封禁 600 秒：现存双令牌与登录立即 401 + 209 (ACCOUNT_BANNED)，同时数据库 status 保持 1。
        mockMvc.perform(post("/admin/system/sysUser/{id}/ban", target.getId())
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seconds\":600}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertEquals(1, sysUserService.getById(target.getId()).getStatus());
        mockMvc.perform(get("/admin/system/index/info").header("token", accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209))
                .andExpect(jsonPath("$.data.reason").value("ACCOUNT_BANNED"))
                .andExpect(jsonPath("$.message").value("账号已被临时封禁"));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209))
                .andExpect(jsonPath("$.data.reason").value("ACCOUNT_BANNED"));
        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new-contract-user\",\"password\":\"111111\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209))
                .andExpect(jsonPath("$.data.reason").value("ACCOUNT_BANNED"));

        // 解除封禁后可恢复登录。
        mockMvc.perform(post("/admin/system/sysUser/{id}/unban", target.getId())
                        .header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new-contract-user\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").isNotEmpty());
    }

    @Test
    public void disablingAdvancesTokenVersionAndUnbanNeverResurrectsOrOverwritesPermanentDisable() throws Exception {
        String adminToken = loginToken("admin", "111111");
        saveContractUser(adminToken, "new-contract-user", "111111");
        SysUser target = sysUserService.getUserByUserName("new-contract-user");
        long versionBefore = target.tokenVersionOrDefault();

        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new-contract-user\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String accessToken = JsonPath.read(loginBody, "$.data.token");
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        // 停用推进 token_version，并置 Sa-Token 永久停用（-1L）。
        mockMvc.perform(put("/admin/system/sysUser/updateStatus/{id}/0", target.getId())
                        .header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(versionBefore + 1, sysUserService.getById(target.getId()).tokenVersionOrDefault());
        assertTrue(tokenSessionService.isPermanentlyDisabled(target.getId()));

        // 有限时长封禁不得覆盖永久停用。
        mockMvc.perform(post("/admin/system/sysUser/{id}/ban", target.getId())
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seconds\":60}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("账号已停用，不能进行临时封禁"));
        assertTrue(tokenSessionService.isPermanentlyDisabled(target.getId()));
        assertEquals(-1L, tokenSessionService.getDisableTime(target.getId()));

        // 解封必须校验数据库 status，不得把永久停用误启用。
        mockMvc.perform(post("/admin/system/sysUser/{id}/unban", target.getId())
                        .header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("账号已停用，不能通过解封恢复"));
        assertEquals(0, sysUserService.getById(target.getId()).getStatus());
        assertTrue(tokenSessionService.isPermanentlyDisabled(target.getId()));

        // 即使 Sa-Token 封禁标记与数据库 status 被外部放开，旧令牌也因 token_version 不一致被拒绝。
        tokenSessionService.enableUser(target.getId());
        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = ?", target.getId());
        mockMvc.perform(get("/admin/system/index/info").header("token", accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        assertRefreshRejected(refreshToken);
    }

    @Test
    public void disablingAndReenablingUserViaUpdateEndpointSyncsSaTokenSessions() throws Exception {
        String adminToken = loginToken("admin", "111111");
        saveContractUser(adminToken, "new-contract-user", "111111");
        SysUser user = sysUserService.getUserByUserName("new-contract-user");

        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new-contract-user\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String accessToken = JsonPath.read(loginBody, "$.data.token");
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        // 通过编辑用户接口将 status 设为 0（停用）：既有双令牌必须立即被 401 + 209 拒绝。
        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + user.getId() + ",\"name\":\"停用测试\",\"status\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/system/index/info").header("token", accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));

        // 通过编辑用户接口重新启用：停用前签发的旧令牌不能随解封复活。
        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + user.getId() + ",\"name\":\"停用测试\",\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/system/index/info").header("token", accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        assertRefreshRejected(refreshToken);
    }

    @Test
    public void disabledUserCannotEnter() throws Exception {
        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"disabled_user\",\"password\":\"111111\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209))
                .andExpect(jsonPath("$.message").value("账号已停用"));
    }

    @Test
    public void wrongPasswordCannotEnter() throws Exception {
        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("认证失败"))
                .andExpect(jsonPath("$.data.token").doesNotExist());
    }

    @Test
    public void unknownUsernameCannotEnterTheSameWay() throws Exception {
        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"no-such-user\",\"password\":\"111111\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("认证失败"))
                .andExpect(jsonPath("$.data.token").doesNotExist());
    }

    @Test
    public void disabledUserWithWrongPasswordCannotEnterTheSameWay() throws Exception {
        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"disabled_user\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("认证失败"))
                .andExpect(jsonPath("$.data.token").doesNotExist());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    public void repeatedFailuresLockTheAccountEvenWhenTheCorrectPasswordArrivesLater(CapturedOutput output)
            throws Exception {
        String adminToken = loginToken("admin", "111111");
        saveContractUser(adminToken, "lock-contract-user", "111111");
        String source = "203.0.113.10";
        jdbcTemplate.update("DELETE FROM sys_login_log WHERE username = ?", "lock-contract-user");

        loginClock.useFixed(Instant.parse("2026-10-29T00:00:00Z"));
        for (int failure = 1; failure <= 5; failure += 1) {
            assertLoginCode("lock-contract-user", "wrong-" + failure, source, 208);
        }
        for (long waitSeconds : new long[]{1, 2, 4, 8, 16}) {
            loginClock.advance(Duration.ofSeconds(waitSeconds));
            assertLoginCode("lock-contract-user", "wrong-again", source, 208);
        }

        // Backoff alone would be over after thirty seconds; the fifteen minute lock must outlast it.
        loginClock.advance(Duration.ofSeconds(31));
        String locked = loginBody("lock-contract-user", "111111", source);
        assertEquals(208, JsonPath.<Integer>read(locked, "$.code").intValue());
        assertTrue(JsonPath.<String>read(locked, "$.message").contains("频繁"));
        assertEquals(1, loginLogCount("lock-contract-user", 2, "账号锁定"), "lock is a database row");
        // 被锁定挡下的尝试只留应用日志，不写库（ADR 0054）。
        assertTrue(output.getOut().contains("login audit event=locked"));

        loginClock.advance(Duration.ofMinutes(15).minusSeconds(31));
        assertLoginCode("lock-contract-user", "111111", source, 200);
        assertEquals(1, loginLogCount("lock-contract-user", 3, "账号解锁"), "lazy unlock is a database row");
    }

    @Test
    public void aSuccessfulLoginClearsTheFailuresRecordedBeforeIt() throws Exception {
        String adminToken = loginToken("admin", "111111");
        saveContractUser(adminToken, "reset-contract-user", "111111");
        String source = "203.0.113.11";

        for (int failure = 1; failure <= 4; failure += 1) {
            assertLoginCode("reset-contract-user", "wrong-" + failure, source, 208);
        }
        assertLoginCode("reset-contract-user", "111111", source, 200);

        // Without the reset these four would cross the backoff threshold and refuse the password.
        for (int failure = 1; failure <= 4; failure += 1) {
            assertLoginCode("reset-contract-user", "wrong-again-" + failure, source, 208);
        }
        assertLoginCode("reset-contract-user", "111111", source, 200);
    }

    @Test
    public void anUnknownUsernameIsThrottledWithTheSameThresholds() throws Exception {
        String source = "203.0.113.12";

        loginClock.useFixed(Instant.parse("2026-10-29T00:00:00Z"));
        for (int failure = 1; failure <= 5; failure += 1) {
            assertLoginCode("no-such-lock-user", "wrong-" + failure, source, 208);
        }
        for (long waitSeconds : new long[]{1, 2, 4, 8, 16}) {
            loginClock.advance(Duration.ofSeconds(waitSeconds));
            assertLoginCode("no-such-lock-user", "wrong-again", source, 208);
        }

        loginClock.advance(Duration.ofSeconds(31));
        String locked = loginBody("no-such-lock-user", "111111", source);
        assertEquals(208, JsonPath.<Integer>read(locked, "$.code").intValue());
        assertTrue(JsonPath.<String>read(locked, "$.message").contains("频繁"));
    }

    @Test
    public void protectedEndpointWithoutTokenReturnsUnified401() throws Exception {
        mockMvc.perform(get("/admin/system/index/info"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    public void anonymousWrongMethodOnTheLoginPathReturnsTheUnified401() throws Exception {
        // GET 打到 POST-only 的登录路径：过去由 Spring Security 默认拒绝成 403 + 空体，
        // 现在走统一入口点（#145）——与其它未认证请求同一套 401 + code 208 响应体。
        mockMvc.perform(get("/admin/system/index/login"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("认证失败"));
    }

    @Test
    public void loginTokenCanAccessCurrentUserInfo() throws Exception {
        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String token = JsonPath.read(loginBody, "$.data.token");

        mockMvc.perform(get("/admin/system/index/info")
                        .header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.name").value("管理员"))
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.permissions").isArray())
                .andExpect(jsonPath("$.data.menus").exists());
    }

    private String loginToken(String username, String password) throws Exception {
        String response = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(response, "$.data.token");
    }

    private void saveContractUser(String adminToken, String username, String password) throws Exception {
        mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\","
                                + "\"name\":\"锁定测试用户\",\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private void assertLoginCode(String username, String password, String source, int expectedCode)
            throws Exception {
        String body = loginBody(username, password, source);
        assertEquals(expectedCode, JsonPath.<Integer>read(body, "$.code").intValue(), body);
    }

    private int loginLogCount(String username, int status, String msg) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_login_log WHERE username = ? AND status = ? AND msg = ?",
                Integer.class, username, status, msg);
    }

    private String loginBody(String username, String password, String source) throws Exception {
        // #145 后登录失败是 401、成功是 200，状态断言交给各用例，这里只取响应体。
        return mockMvc.perform(post("/admin/system/index/login")
                        .header("X-Forwarded-For", source)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private String loginAndReturnBody() throws Exception {
        return mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private void assertRefreshRejected(String token) throws Exception {
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + token + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208))
                .andExpect(jsonPath("$.message").value("认证失败"));
    }

    @TestConfiguration
    public static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            // 值/hash/TTL/SCAN 共用一份实现（ADR 0060 起认证请求会走会话节流与登记列举）。
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }

        @Bean
        @Primary
        public MutableLoginClock loginAttemptTestClock() {
            return new MutableLoginClock();
        }
    }

    /** The limiter reads the clock, so contract tests can walk through backoff and lock windows. */
    static final class MutableLoginClock extends Clock {

        private volatile Clock delegate = Clock.systemUTC();

        void useFixed(Instant instant) {
            delegate = Clock.fixed(instant, ZoneOffset.UTC);
        }

        void advance(Duration duration) {
            delegate = Clock.fixed(delegate.instant().plus(duration), ZoneOffset.UTC);
        }

        void useSystemTime() {
            delegate = Clock.systemUTC();
        }

        @Override
        public ZoneId getZone() {
            return delegate.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return delegate.withZone(zone);
        }

        @Override
        public Instant instant() {
            return delegate.instant();
        }
    }
}
