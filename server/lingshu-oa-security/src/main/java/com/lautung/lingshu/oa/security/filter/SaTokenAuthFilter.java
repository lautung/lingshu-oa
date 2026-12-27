package com.lautung.lingshu.oa.security.filter;

import cn.dev33.satoken.exception.DisableServiceException;
import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.SaTokenException;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.lautung.lingshu.oa.common.result.AuthFailureSemantics;
import com.lautung.lingshu.oa.security.config.PublicApiPaths;
import com.lautung.lingshu.oa.security.custom.AccountStatus;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.response.AuthenticationRejections;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.security.session.UserSessionStateProvider;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

/**
 * Sa-Token 请求认证过滤器（#352/#353）：
 * <ul>
 *     <li>在 DispatcherServlet 分发之前校验匿名白名单（含 HTTP 方法语义），确保匿名错误方法统一返回 401 + 208。</li>
 *     <li>业务请求直接基于 Sa-Token 原生会话与封禁态核验，并按 60 秒节流刷新最后活跃时间。</li>
 * </ul>
 */
public class SaTokenAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SaTokenAuthFilter.class);

    private final TokenSessionService tokenSessionService;
    private final UserSessionStateProvider userSessionStateProvider;

    public SaTokenAuthFilter(TokenSessionService tokenSessionService) {
        this(tokenSessionService, null);
    }

    public SaTokenAuthFilter(
            TokenSessionService tokenSessionService,
            UserSessionStateProvider userSessionStateProvider
    ) {
        this.tokenSessionService = tokenSessionService;
        this.userSessionStateProvider = userSessionStateProvider;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (PublicApiPaths.permitsAnonymous(request.getMethod(), request.getRequestURI())) {
            filterChain.doFilter(request, response);
            return;
        }
        try {
            try {
                StpUtil.checkLogin();
                Object loginId = StpUtil.getLoginId();
                StpUtil.checkDisable(loginId);

                Long userId = TokenSessionService.parseLoginId(loginId);
                SaSession tokenSession = StpUtil.getTokenSession();
                long tokenVersion = TokenSessionService.resolveTokenVersion(tokenSession);
                if (userSessionStateProvider != null) {
                    Optional<UserSessionStateProvider.UserSessionState> userState =
                            userId == null ? Optional.empty() : userSessionStateProvider.findByUserId(userId);
                    if (userState.isEmpty()) {
                        AuthenticationRejections.write(response, AuthFailureSemantics.INVALID_TOKEN);
                        return;
                    }
                    UserSessionStateProvider.UserSessionState state = userState.get();
                    if (!AccountStatus.isEnabled(state.status())) {
                        AuthenticationRejections.write(response, AuthFailureSemantics.ACCOUNT_DISABLED);
                        return;
                    }
                    if (tokenVersion != state.tokenVersion()) {
                        AuthenticationRejections.write(response, AuthFailureSemantics.INVALID_TOKEN);
                        return;
                    }
                }

                String sessionId = TokenSessionService.resolveSessionId(tokenSession);
                tokenSessionService.touch(tokenSession);

                String username = tokenSession == null
                        ? null
                        : tokenSession.getString(TokenSessionService.KEY_USERNAME);
                LoginUserInfoHelper.bindRequestContext(userId, username, sessionId);
            } catch (NotLoginException e) {
                AuthenticationRejections.write(response, AuthFailureSemantics.forNotLoginType(e.getType()));
                return;
            } catch (DisableServiceException e) {
                AuthenticationRejections.write(response, AuthFailureSemantics.forDisableTime(e.getDisableTime()));
                return;
            } catch (SaTokenException e) {
                log.warn("Unexpected Sa-Token exception during authentication: {}", e.getMessage());
                AuthenticationRejections.write(response, AuthFailureSemantics.INVALID_TOKEN);
                return;
            }

            filterChain.doFilter(request, response);
        } finally {
            LoginUserInfoHelper.clear();
        }
    }
}
