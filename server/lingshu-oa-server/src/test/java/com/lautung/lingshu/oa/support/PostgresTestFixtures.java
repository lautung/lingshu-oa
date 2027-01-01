package com.lautung.lingshu.oa.support;

import com.jayway.jsonpath.JsonPath;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 真实 PostgreSQL 集成测试的共享夹具（#639 review）：登录取 token、统一信封读取/断言、
 * 计数与 JSON 数值断言、以及按前缀清理身份权限测试数据，减少各 {@code Postgres*DbIntegration}
 * 类里重复的私有辅助。
 */
public final class PostgresTestFixtures {

    private PostgresTestFixtures() {
    }

    public record Outcome(int httpStatus, int code, String message) {
    }

    /** 走真实登录接口返回 data.token（HTTP 200 且业务码 200）。 */
    public static String login(MockMvc mockMvc, String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.data.token");
    }

    /** 从 MockMvc 响应读取统一信封的 HTTP 状态、业务 code 与 message。 */
    public static Outcome readOutcome(MvcResult result) {
        try {
            String body = result.getResponse().getContentAsString();
            Integer code = JsonPath.read(body, "$.code");
            String message = body.contains("\"message\"") ? JsonPath.read(body, "$.message") : null;
            return new Outcome(result.getResponse().getStatus(), code, message);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "无法解析响应: HTTP " + result.getResponse().getStatus(), e);
        }
    }

    /** 并发动作线程收集的异常列表应全部为空。 */
    public static void assertNoErrors(List<Throwable> errors) {
        List<Throwable> failures = errors.stream().filter(Objects::nonNull).toList();
        assertTrue(failures.isEmpty(), "并发动作出现异常: " + failures);
    }

    /** 单值整数计数（null 归一为 0）。 */
    public static int count(JdbcTemplate jdbcTemplate, String sql) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class);
        return value == null ? 0 : value;
    }

    /** 单值长整数计数（null 归一为 0）。 */
    public static long countLong(JdbcTemplate jdbcTemplate, String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }

    /** 从 JSON 响应按 JsonPath 读取数值并转 long。 */
    public static long longValue(MvcResult result, String path) throws Exception {
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), path)).longValue();
    }

    /** 金额/小时数 BigDecimal 字符串比较（按数值相等，不用 toString 比较）。 */
    public static void assertDecimal(String expected, Object actual) {
        assertNotNull(actual, "金额/小时数不应为空");
        assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(String.valueOf(actual))),
                "expected " + expected + " but was " + actual);
    }

    public static String adminToken(TestAuthTokens authTokens) {
        return authTokens.token(1L, "admin");
    }

    public static String token(TestAuthTokens authTokens, long userId, String username) {
        return authTokens.token(userId, username);
    }

    /**
     * 按前缀清理用户/角色/部门/日志测试数据（无菜单夹具）。
     */
    public static void cleanIdentityFixtures(JdbcTemplate jdbcTemplate,
                                             String usernamePattern,
                                             String roleCodePattern,
                                             String deptNamePattern) {
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id IN "
                + "(SELECT id FROM sys_role WHERE role_code LIKE '" + roleCodePattern + "')");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE '" + usernamePattern + "') "
                + "OR role_id IN (SELECT id FROM sys_role WHERE role_code LIKE '" + roleCodePattern + "')");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id IN "
                + "(SELECT id FROM sys_role WHERE role_code LIKE '" + roleCodePattern + "')");
        jdbcTemplate.update("DELETE FROM sys_user_post WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE '" + usernamePattern + "')");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE '" + usernamePattern + "'");
        jdbcTemplate.update("DELETE FROM sys_role WHERE role_code LIKE '" + roleCodePattern + "'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE '" + deptNamePattern + "'");
        jdbcTemplate.update("DELETE FROM sys_oper_log WHERE oper_name LIKE '" + usernamePattern + "'");
        jdbcTemplate.update("DELETE FROM sys_login_log WHERE username LIKE '" + usernamePattern + "'");
    }

    /**
     * 按前缀清理含菜单夹具的用户/角色/部门/日志测试数据。
     */
    public static void cleanIdentityFixturesWithMenus(JdbcTemplate jdbcTemplate,
                                                      String usernamePattern,
                                                      String roleCodePattern,
                                                      String deptNamePattern,
                                                      String menuPathPattern,
                                                      String menuPermsPattern,
                                                      String menuNamePattern) {
        String menuPredicate = "path LIKE '" + menuPathPattern + "' OR perms LIKE '"
                + menuPermsPattern + "' OR name LIKE '" + menuNamePattern + "'";
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE menu_id IN "
                + "(SELECT id FROM sys_menu WHERE " + menuPredicate + ") "
                + "OR role_id IN (SELECT id FROM sys_role WHERE role_code LIKE '" + roleCodePattern + "')");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE '" + usernamePattern + "') "
                + "OR role_id IN (SELECT id FROM sys_role WHERE role_code LIKE '" + roleCodePattern + "')");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id IN "
                + "(SELECT id FROM sys_role WHERE role_code LIKE '" + roleCodePattern + "')");
        jdbcTemplate.update("DELETE FROM sys_user_post WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE '" + usernamePattern + "')");
        jdbcTemplate.update("DELETE FROM sys_menu WHERE " + menuPredicate);
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE '" + usernamePattern + "'");
        jdbcTemplate.update("DELETE FROM sys_role WHERE role_code LIKE '" + roleCodePattern + "'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE '" + deptNamePattern + "'");
        jdbcTemplate.update("DELETE FROM sys_oper_log WHERE oper_name LIKE '" + usernamePattern + "'");
        jdbcTemplate.update("DELETE FROM sys_login_log WHERE username LIKE '" + usernamePattern + "'");
    }
}
