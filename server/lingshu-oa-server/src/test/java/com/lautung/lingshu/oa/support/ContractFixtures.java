package com.lautung.lingshu.oa.support;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 合同测试共用的夹具复位（JDBC 部分）：种子用户复位到种子形状、清掉测试自建的临时角色。
 * Redis 侧由各套件用 {@link InMemoryRedisTemplate#clear()} 自理。
 */
public final class ContractFixtures {

    private ContractFixtures() {
    }

    /** 种子用户 1/2（admin、user）复位：status=1、未删、token_version=0。 */
    public static void resetSeededUsers(JdbcTemplate jdbcTemplate) {
        jdbcTemplate.update("UPDATE sys_user SET status = 1, is_deleted = 0, token_version = 0 "
                + "WHERE id IN (1, 2)");
    }

    /**
     * 清空审批合同账号（{@code alice/zhangsan/lisi/eve}）的角色绑定。
     *
     * <p>合同测试共用同一个 {@code jdbc:h2:mem}：别的套件可能把角色挂在这些账号上且不在
     * {@code @AfterEach} 清洗，而 {@code DataScopeResolver} 对 {@code data_scope} 为 null 的角色
     * 按档位 5 解析——残留绑定会让数据范围凭空多出一条「本人行」，只断言五档部门集的用例
     * 随执行顺序转红。断言数据范围的类在 {@code @BeforeEach} 先调本方法，范围就只由本类夹具决定。
     */
    public static void clearApprovalAccountRoles(JdbcTemplate jdbcTemplate) {
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username IN ('alice', 'zhangsan', 'lisi', 'eve'))");
    }

    /** 清掉合同测试自建的临时只读角色（角色本体、用户授予、菜单授予三处）。 */
    public static void deleteAdHocRole(JdbcTemplate jdbcTemplate, long roleId) {
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id = ?", roleId);
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = ?", roleId);
        jdbcTemplate.update("DELETE FROM sys_role WHERE id = ?", roleId);
    }
}
