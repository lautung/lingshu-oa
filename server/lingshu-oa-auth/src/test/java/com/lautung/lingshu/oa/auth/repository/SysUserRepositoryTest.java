package com.lautung.lingshu.oa.auth.repository;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.vo.system.SysUserQueryVo;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用户列表/导出共用查询条件（#259/#455，ADR 0057/0086）：部门子树与 DataScope 的 SQL 形状
 * 从 controller 测试搬回 Repository 层，条件组装仍只有一份。
 */
class SysUserRepositoryTest {

    private final SysUserRepository repository = new SysUserRepository();

    @BeforeAll
    static void initTableMetadata() {
        // Lambda wrapper 需要 SysUser 的列元数据，纯单元测试里手工初始化（testing.md）。
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysUser.class);
    }

    @Test
    void scopesTheUserPageByDepartmentAndOwnRow() {
        SysUserQueryVo query = new SysUserQueryVo();

        String sql = repository.buildUserQuery(
                query, List.of(), DataScope.of(Set.of(10L, 11L), 7L), false).getSqlSegment();

        assertTrue(sql.contains("dept_id IN"), sql);
        assertTrue(sql.contains("OR"), sql);
        assertTrue(sql.contains("id ="), sql);
    }

    @Test
    void emptyDataScopeReturnsZeroRowsInsteadOfEverything() {
        SysUserQueryVo query = new SysUserQueryVo();

        String sql = repository.buildUserQuery(
                query, List.of(), DataScope.of(Set.of(), null), false).getSqlSegment();

        assertTrue(sql.contains("1 = 0"), sql);
        assertFalse(sql.contains("dept_id"), sql);
    }

    @Test
    void selfOnlyScopeUsesTheUserRowWithoutADepartmentPredicate() {
        SysUserQueryVo query = new SysUserQueryVo();

        String sql = repository.buildUserQuery(
                query, List.of(), DataScope.of(Set.of(), 7L), false).getSqlSegment();

        assertTrue(sql.contains("id ="), sql);
        assertFalse(sql.contains("dept_id"), sql);
        assertFalse(sql.contains("1 = 0"), sql);
    }

    @Test
    void unrestrictedScopeAddsNoPredicate() {
        SysUserQueryVo query = new SysUserQueryVo();

        String sql = repository.buildUserQuery(
                query, List.of(), DataScope.unrestricted(), false).getSqlSegment();

        assertEquals("", sql);
    }

    @Test
    void departmentFilterWithEmptySubtreeReturnsZeroRows() {
        SysUserQueryVo query = new SysUserQueryVo();
        query.setDeptId(9L);

        String sql = repository.buildUserQuery(
                query, List.of(), DataScope.unrestricted(), false).getSqlSegment();

        assertTrue(sql.contains("1 = 0"), sql);
    }

    @Test
    void scopedIdQueryAppliesSameDataScopeAndFailsClosedOnNullScope() {
        String scopedSql = repository.buildScopedIdQuery(
                7L, DataScope.of(Set.of(10L), 7L)).getSqlSegment();
        assertTrue(scopedSql.contains("id ="), scopedSql);
        assertTrue(scopedSql.contains("dept_id IN"), scopedSql);
        assertTrue(scopedSql.contains("OR"), scopedSql);

        String emptySql = repository.buildScopedIdQuery(
                7L, DataScope.of(Set.of(), null)).getSqlSegment();
        assertTrue(emptySql.contains("1 = 0"), emptySql);

        String nullSql = repository.buildScopedIdQuery(7L, null).getSqlSegment();
        assertTrue(nullSql.contains("1 = 0"), nullSql);
    }
}
