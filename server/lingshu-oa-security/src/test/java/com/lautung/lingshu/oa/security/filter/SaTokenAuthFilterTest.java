package com.lautung.lingshu.oa.security.filter;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.config.SaTokenConfig;
import cn.dev33.satoken.dao.SaTokenDaoDefaultImpl;
import cn.dev33.satoken.exception.NotSafeException;
import cn.dev33.satoken.exception.SaTokenException;
import cn.dev33.satoken.filter.SaTokenContextFilterForJakartaServlet;
import cn.dev33.satoken.listener.SaTokenEventCenter;
import cn.dev33.satoken.listener.SaTokenListener;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.servlet.model.SaRequestForServlet;
import cn.dev33.satoken.servlet.model.SaResponseForServlet;
import cn.dev33.satoken.servlet.model.SaStorageForServlet;
import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.strategy.SaStrategy;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.session.InMemorySessionRedisTemplate;
import com.lautung.lingshu.oa.security.session.SaTokenSessionListener;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.security.session.UserSessionStateProvider;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SaTokenAuthFilterTest {

    private TokenSessionService tokenSessionService;
    private SaTokenAuthFilter authFilter;
    private SaTokenContextFilterForJakartaServlet contextFilter;
    private List<SaTokenListener> previousListeners;

    @BeforeEach
    void setUp() {
        SaStrategy.instance.createSaRequest = req -> new SaRequestForServlet((HttpServletRequest) req);
        SaStrategy.instance.createSaResponse = res -> new SaResponseForServlet((HttpServletResponse) res);
        SaStrategy.instance.createSaStorage = req -> new SaStorageForServlet((HttpServletRequest) req);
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
        SaTokenEventCenter.registerListener(new SaTokenSessionListener());

        tokenSessionService = new TokenSessionService(new InMemorySessionRedisTemplate());
        authFilter = new SaTokenAuthFilter(tokenSessionService);
        contextFilter = new SaTokenContextFilterForJakartaServlet();
    }

    @AfterEach
    void tearDown() {
        SaTokenEventCenter.setListenerList(new ArrayList<>(previousListeners));
        SaManager.setSaTokenDao(new SaTokenDaoDefaultImpl());
    }

    @Test
    void anonymousWrongMethodOnLoginIsRejectedWith401AndCode208() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/system/index/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reachedChain = new AtomicBoolean(false);

        runThroughFilters(request, response, (req, res) -> reachedChain.set(true));

        assertFalse(reachedChain.get());
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":208"));
    }

    @Test
    void validTokenBindsRequestContextAndTouchesNativeTokenSession() throws Exception {
        TokenSessionService.TokenPair pair = tokenSessionService.issueTokens(
                7L, "alice", "爱丽丝", "203.0.113.10", "Chrome");

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/system/index/info");
        request.addHeader("token", pair.token());
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicLong capturedUserId = new AtomicLong();
        AtomicReference<String> capturedUsername = new AtomicReference<>();
        AtomicReference<String> capturedSessionId = new AtomicReference<>();

        runThroughFilters(request, response, (req, res) -> {
            capturedUserId.set(LoginUserInfoHelper.getUserId());
            capturedUsername.set(LoginUserInfoHelper.getUsername());
            capturedSessionId.set(LoginUserInfoHelper.getSessionId());
        });

        assertEquals(200, response.getStatus());
        assertEquals(7L, capturedUserId.get());
        assertEquals("alice", capturedUsername.get());
        assertEquals(pair.sessionId(), capturedSessionId.get());
        assertNotNull(StpUtil.getTokenSessionByToken(pair.token()).get(TokenSessionService.KEY_LAST_TOUCH_AT));
    }

    @Test
    void disabledUserTokenIsRejectedWith401AndCode209() throws Exception {
        TokenSessionService.TokenPair pair = tokenSessionService.issueTokens(
                7L, "alice", "爱丽丝", "203.0.113.10", "Chrome");
        tokenSessionService.disableUser(7L, 300);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/system/index/info");
        request.addHeader("token", pair.token());
        MockHttpServletResponse response = new MockHttpServletResponse();

        runThroughFilters(request, response, new MockFilterChain());

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":209"));
        assertTrue(response.getContentAsString().contains("\"reason\":\"ACCOUNT_BANNED\""));
        assertTrue(response.getContentAsString().contains("封禁"));
    }

    @Test
    void permanentlyDisabledUserTokenIsRejectedWith401AndCode209DisabledReason() throws Exception {
        TokenSessionService.TokenPair pair = tokenSessionService.issueTokens(
                7L, "alice", "爱丽丝", "203.0.113.10", "Chrome");
        tokenSessionService.disableUser(7L);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/system/index/info");
        request.addHeader("token", pair.token());
        MockHttpServletResponse response = new MockHttpServletResponse();

        runThroughFilters(request, response, new MockFilterChain());

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":209"));
        assertTrue(response.getContentAsString().contains("\"reason\":\"ACCOUNT_DISABLED\""));
        assertTrue(response.getContentAsString().contains("账号已停用"));
    }

    @Test
    void kickedOutSessionIsRejectedWith401AndCode208() throws Exception {
        TokenSessionService.TokenPair pair = tokenSessionService.issueTokens(
                7L, "alice", "爱丽丝", "203.0.113.10", "Chrome");
        tokenSessionService.forceLogout(pair.sessionId());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/system/index/info");
        request.addHeader("token", pair.token());
        MockHttpServletResponse response = new MockHttpServletResponse();

        runThroughFilters(request, response, new MockFilterChain());

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":208"));
        assertTrue(response.getContentAsString().contains("\"reason\":\"KICK_OUT\""));
        assertTrue(response.getContentAsString().contains("强制下线"));
    }

    @Test
    void replacedSessionIsRejectedWith401AndCode208ReplacedReason() throws Exception {
        SaManager.getConfig().setIsConcurrent(false);
        TokenSessionService.TokenPair first = tokenSessionService.issueTokens(
                7L, "alice", "爱丽丝", "203.0.113.10", "Chrome");
        tokenSessionService.issueTokens(
                7L, "alice", "爱丽丝", "203.0.113.11", "Chrome");

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/system/index/info");
        request.addHeader("token", first.token());
        MockHttpServletResponse response = new MockHttpServletResponse();

        runThroughFilters(request, response, new MockFilterChain());

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":208"));
        assertTrue(response.getContentAsString().contains("\"reason\":\"BE_REPLACED\""));
        assertTrue(response.getContentAsString().contains("顶下线"));
    }

    @Test
    void blankSessionIdDoesNotFallBackToRawAccessToken() throws Exception {
        String accessToken = StpUtil.stpLogic.createLoginSession(
                7L, new cn.dev33.satoken.stp.parameter.SaLoginParameter().setRightNowCreateTokenSession(true));
        SaSession tokenSession = StpUtil.getTokenSessionByToken(accessToken);
        tokenSession.set(TokenSessionService.KEY_USERNAME, "alice");
        tokenSession.set(TokenSessionService.KEY_SESSION_ID, "  ");

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/system/index/info");
        request.addHeader("token", accessToken);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> capturedSessionId = new AtomicReference<>("unset");
        AtomicReference<String> capturedUsername = new AtomicReference<>();

        runThroughFilters(request, response, (req, res) -> {
            capturedSessionId.set(LoginUserInfoHelper.getSessionId());
            capturedUsername.set(LoginUserInfoHelper.getUsername());
        });

        assertEquals(200, response.getStatus());
        assertEquals("alice", capturedUsername.get());
        assertNull(capturedSessionId.get());
    }

    @Test
    void staleTokenVersionIsRejectedWith401AndCode208WithoutTouchingSession() throws Exception {
        TokenSessionService.TokenPair pair = tokenSessionService.issueTokens(
                7L, "alice", "爱丽丝", "203.0.113.10", "Chrome", 1L);
        SaTokenAuthFilter versionAwareFilter = new SaTokenAuthFilter(
                tokenSessionService,
                userId -> Optional.of(new UserSessionStateProvider.UserSessionState(1, 2L)));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/system/index/info");
        request.addHeader("token", pair.token());
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reachedChain = new AtomicBoolean(false);

        contextFilter.doFilter(request, response,
                (req, res) -> versionAwareFilter.doFilter(req, res, (r, s) -> reachedChain.set(true)));

        assertFalse(reachedChain.get());
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":208"));
        assertNull(StpUtil.getTokenSessionByToken(pair.token()).get(TokenSessionService.KEY_LAST_TOUCH_AT));
    }

    @Test
    void disabledDatabaseStatusIsRejectedWith401AndCode209EvenWithoutSaTokenDisable() throws Exception {
        TokenSessionService.TokenPair pair = tokenSessionService.issueTokens(
                7L, "alice", "爱丽丝", "203.0.113.10", "Chrome", 1L);
        SaTokenAuthFilter stateAwareFilter = new SaTokenAuthFilter(
                tokenSessionService,
                userId -> Optional.of(new UserSessionStateProvider.UserSessionState(0, 1L)));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/system/index/info");
        request.addHeader("token", pair.token());
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reachedChain = new AtomicBoolean(false);

        contextFilter.doFilter(request, response,
                (req, res) -> stateAwareFilter.doFilter(req, res, (r, s) -> reachedChain.set(true)));

        assertFalse(reachedChain.get());
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":209"));
        assertTrue(response.getContentAsString().contains("\"reason\":\"ACCOUNT_DISABLED\""));
    }

    @Test
    void missingOrDeletedDatabaseUserIsRejectedWith401AndCode208WhenStateProviderIsWired() throws Exception {
        TokenSessionService.TokenPair pair = tokenSessionService.issueTokens(
                7L, "alice", "爱丽丝", "203.0.113.10", "Chrome", 1L);
        SaTokenAuthFilter stateAwareFilter = new SaTokenAuthFilter(
                tokenSessionService,
                userId -> Optional.empty());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/system/index/info");
        request.addHeader("token", pair.token());
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reachedChain = new AtomicBoolean(false);

        contextFilter.doFilter(request, response,
                (req, res) -> stateAwareFilter.doFilter(req, res, (r, s) -> reachedChain.set(true)));

        assertFalse(reachedChain.get());
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":208"));
        assertTrue(response.getContentAsString().contains("\"reason\":\"INVALID_TOKEN\""));
        assertNull(StpUtil.getTokenSessionByToken(pair.token()).get(TokenSessionService.KEY_LAST_TOUCH_AT));
    }

    @Test
    void unexpectedSaTokenExceptionDuringAuthIsMappedTo401AndInvalidToken() throws Exception {
        SaManager.setSaTokenDao(new SaTokenDaoDefaultImpl() {
            @Override
            public String get(String key) {
                throw new SaTokenException("corrupt sa-token entry");
            }
        });

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/system/index/info");
        request.addHeader("token", "corrupt-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reachedChain = new AtomicBoolean(false);

        runThroughFilters(request, response, (req, res) -> reachedChain.set(true));

        assertFalse(reachedChain.get());
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":208"));
        assertTrue(response.getContentAsString().contains("\"reason\":\"INVALID_TOKEN\""));
        assertNull(LoginUserInfoHelper.getUserId());
    }

    @Test
    void downstreamSaTokenExceptionFromFilterChainIsNotSwallowedAsAuthFailure() throws Exception {
        TokenSessionService.TokenPair pair = tokenSessionService.issueTokens(
                7L, "alice", "爱丽丝", "203.0.113.10", "Chrome");

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/admin/system/sysUser/resetPassword");
        request.addHeader("token", pair.token());
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThrows(NotSafeException.class, () -> runThroughFilters(request, response, (req, res) -> {
            throw new NotSafeException("login", pair.token(), "default");
        }));
        assertNull(LoginUserInfoHelper.getUserId());
    }

    private void runThroughFilters(
            MockHttpServletRequest request,
            MockHttpServletResponse response,
            FilterChain targetChain
    ) throws Exception {
        contextFilter.doFilter(request, response, (req, res) -> authFilter.doFilter(req, res, targetChain));
    }
}
