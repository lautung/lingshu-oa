package com.lautung.lingshu.oa.security.config;

public final class PublicApiPaths {

    private static final String ACTUATOR_HEALTH_PATH = "/actuator/health";
    private static final String ACTUATOR_HEALTH_PREFIX = ACTUATOR_HEALTH_PATH + "/";
    private static final String LOGIN_PATH = "/admin/system/index/login";
    private static final String LOGOUT_PATH = "/admin/system/index/logout";
    private static final String REFRESH_PATH = "/admin/system/index/refresh";
    private static final String REGISTER_PATH = "/admin/system/index/register";
    private static final String REGISTER_SWITCH_PATH = REGISTER_PATH + "/switch";

    public static final String[] REQUEST_MATCHERS = {
            LOGOUT_PATH,
            REFRESH_PATH,
            REGISTER_PATH,
            REGISTER_SWITCH_PATH,
            "/v3/api-docs",
            "/v3/api-docs/**",
            "/swagger-ui/**",
            "/swagger-ui.html",
            ACTUATOR_HEALTH_PATH,
            ACTUATOR_HEALTH_PREFIX + "**",
            "/favicon.ico",
            "/webjars/**"
    };

    private PublicApiPaths() {
    }

    /**
     * 按 HTTP 方法与路径同时判定是否匿名放行：登录/退出/续期/注册仅放行 POST，
     * 注册开关与静态/健康/文档端点仅放行 GET/HEAD，保证匿名错误方法（如 GET /login）
     * 在鉴权层即按 401 + 208 拒绝（#145）。
     */
    public static boolean permitsAnonymous(String method, String uri) {
        if (method == null || uri == null || uri.isEmpty() || climbsDirectories(uri)) {
            return false;
        }
        if ("POST".equalsIgnoreCase(method)) {
            return LOGIN_PATH.equals(uri)
                    || LOGOUT_PATH.equals(uri)
                    || REFRESH_PATH.equals(uri)
                    || REGISTER_PATH.equals(uri);
        }
        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)) {
            return REGISTER_SWITCH_PATH.equals(uri) || isAnonymousReadResource(uri);
        }
        return false;
    }

    private static boolean isAnonymousReadResource(String uri) {
        return "/v3/api-docs".equals(uri)
                || uri.startsWith("/v3/api-docs/")
                || ACTUATOR_HEALTH_PATH.equals(uri)
                || uri.startsWith(ACTUATOR_HEALTH_PREFIX)
                || "/swagger-ui.html".equals(uri)
                || uri.startsWith("/swagger-ui/")
                || "/favicon.ico".equals(uri)
                || uri.startsWith("/webjars/");
    }

    /**
     * A whitelist match must never survive a parent-directory segment: the prefix checks below
     * are literal, so `/actuator/health/../env` would otherwise inherit the health exemption.
     */
    private static boolean climbsDirectories(String uri) {
        return uri.contains("/../") || uri.endsWith("/..");
    }
}
