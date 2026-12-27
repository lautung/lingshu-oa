package com.lautung.lingshu.oa.security;

import com.lautung.lingshu.oa.security.config.PublicApiPaths;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PublicApiPathsTest {

    @Test
    void rejectsNullAndEmptyMethodOrUri() {
        assertFalse(PublicApiPaths.permitsAnonymous("GET", null));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", ""));
        assertFalse(PublicApiPaths.permitsAnonymous(null, "/admin/system/index/login"));
        assertFalse(PublicApiPaths.permitsAnonymous("", "/actuator/health"));
    }

    @Test
    void permitsEveryAnonymousEndpointWithExpectedMethods() {
        assertTrue(PublicApiPaths.permitsAnonymous("POST", "/admin/system/index/login"));
        assertTrue(PublicApiPaths.permitsAnonymous("POST", "/admin/system/index/logout"));
        assertTrue(PublicApiPaths.permitsAnonymous("POST", "/admin/system/index/refresh"));
        assertTrue(PublicApiPaths.permitsAnonymous("POST", "/admin/system/index/register"));
        assertTrue(PublicApiPaths.permitsAnonymous("GET", "/admin/system/index/register/switch"));
        assertTrue(PublicApiPaths.permitsAnonymous("HEAD", "/admin/system/index/register/switch"));

        for (String method : List.of("GET", "HEAD")) {
            assertTrue(PublicApiPaths.permitsAnonymous(method, "/v3/api-docs"));
            assertTrue(PublicApiPaths.permitsAnonymous(method, "/v3/api-docs/swagger-config"));
            assertTrue(PublicApiPaths.permitsAnonymous(method, "/actuator/health"));
            assertTrue(PublicApiPaths.permitsAnonymous(method, "/swagger-ui.html"));
            assertTrue(PublicApiPaths.permitsAnonymous(method, "/swagger-ui/index.html"));
            assertTrue(PublicApiPaths.permitsAnonymous(method, "/favicon.ico"));
            assertTrue(PublicApiPaths.permitsAnonymous(method, "/webjars/swagger-ui.js"));
        }
    }

    @Test
    void permitsEveryActuatorHealthGroupWithoutOpeningTheRestOfActuator() {
        assertTrue(PublicApiPaths.permitsAnonymous("GET", "/actuator/health/readiness"));
        assertTrue(PublicApiPaths.permitsAnonymous("GET", "/actuator/health/liveness"));
        assertTrue(PublicApiPaths.permitsAnonymous("GET", "/actuator/health/startup"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/actuator"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/actuator/healthz"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/actuator/env"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/actuator/health/../env"));
    }

    @Test
    void keepsBusinessAndRetiredEndpointsBehindAuthentication() {
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/admin/system/sysUser/1/10"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/admin/process/findPending/1/10"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/admin/system/index/register/other"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/admin/system/index/registerX"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/swagger-ui"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/v3/api-docs-other"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/admin/processImage/1"));
        assertFalse(PublicApiPaths.permitsAnonymous("POST", "/admin/processImage/1"));
        assertFalse(Arrays.asList(PublicApiPaths.REQUEST_MATCHERS).contains("/admin/processImage/**"));
    }

    @Test
    void enforcesHttpMethodsOnAnonymousEndpoints() {
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/admin/system/index/login"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/admin/system/index/logout"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/admin/system/index/refresh"));
        assertFalse(PublicApiPaths.permitsAnonymous("GET", "/admin/system/index/register"));
        assertFalse(PublicApiPaths.permitsAnonymous("POST", "/admin/system/index/register/switch"));
        assertFalse(PublicApiPaths.permitsAnonymous("POST", "/actuator/health"));
        assertFalse(PublicApiPaths.permitsAnonymous("POST", "/v3/api-docs"));
        assertFalse(PublicApiPaths.permitsAnonymous("OPTIONS", "/admin/process/approve"));
    }

    @Test
    void legacyOneArgPermitsAnonymousOverloadIsRemoved() throws Exception {
        assertTrue(Arrays.stream(PublicApiPaths.class.getMethods())
                .filter(m -> "permitsAnonymous".equals(m.getName()))
                .noneMatch(m -> m.getParameterCount() == 1));
    }
}
