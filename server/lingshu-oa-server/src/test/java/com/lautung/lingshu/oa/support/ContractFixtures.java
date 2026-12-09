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

    /**
     * 回收 {@code approver-contract-schema.sql} 造出的组织夹具（#403）：角色 821/822/823/825
     * 及其用户角色绑定与菜单授予、岗位 811/812 及用户岗位绑定、部门 801–804，以及脚本改写的
     * {@code sys_user.dept_id}（脚本形状是先整体置空再逐条赋值，所以复位到未挂部门）。
     *
     * <p>装这个夹具的两个审批人类必须在自己清理阶段调用：共用 H2 时残留绑定会让
     * {@code DataScopeResolver} 给这些账号凭空补一条「本人行」，下一个断言数据范围的类就随
     * 执行顺序转红。
     *
     * <p>只按夹具自己的身份 id 删——角色与部门按行 id、岗位绑定按 {@code post_id}（不按
     * {@code user_id}，那是账号维度，会连带删掉别的套件挂给同号账号的岗位）。这里是夹具脚本
     * 里那组 id 的唯一回收方，脚本增删夹具行时同步改这里；重复执行幂等。
     */
    public static void clearApproverOrganizationFixtures(JdbcTemplate jdbcTemplate) {
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id IN (821, 822, 823, 825)");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id IN (821, 822, 823, 825)");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id IN (821, 822, 823, 825)");
        jdbcTemplate.update("DELETE FROM sys_user_post WHERE post_id IN (811, 812)");
        jdbcTemplate.update("DELETE FROM sys_post WHERE id IN (811, 812)");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = NULL WHERE id IN (2, 3, 4, 5)");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE id IN (801, 802, 803, 804)");
    }

    /** 清掉合同测试自建的临时只读角色（角色本体、用户授予、菜单授予三处）。 */
    public static void deleteAdHocRole(JdbcTemplate jdbcTemplate, long roleId) {
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id = ?", roleId);
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = ?", roleId);
        jdbcTemplate.update("DELETE FROM sys_role WHERE id = ?", roleId);
    }
}
