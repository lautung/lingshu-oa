package com.lautung.lingshu.oa.audit.repository;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.audit.entity.SysOperLog;
import com.lautung.lingshu.oa.audit.mapper.SysOperLogMapper;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.system.SysOperLogQueryVo;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 操作日志 Repository 的 Wrapper 纪律（ADR 0045/0054/0057；#448 从 service 单测迁入）：
 * 过滤落到正确的列、排序带 id 定序、数据范围落在 {@code dept_id}/{@code oper_id}、空集是零行。
 */
class SysOperLogRepositoryTest {

    private final SysOperLogMapper operLogMapper = mock(SysOperLogMapper.class);

    private final SysOperLogRepository repository = new SysOperLogRepository();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(repository, "baseMapper", operLogMapper);
    }

    @BeforeAll
    static void initTableMetadata() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysOperLog.class);
    }

    @Test
    void pageFiltersByOperId() {
        Page<SysOperLog> page = new Page<>(1, 10);
        when(operLogMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(page);
        SysOperLogQueryVo query = new SysOperLogQueryVo();
        query.setOperId(301L);

        repository.pageByFilter(page, query, DataScope.unrestricted());

        String sql = capturedSql();
        assertTrue(sql.contains("oper_id ="), "missing oper_id filter in " + sql);
    }

    @Test
    void pageOrdersByCreateTimeThenId() {
        Page<SysOperLog> page = new Page<>(1, 10);
        when(operLogMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(page);

        repository.pageByFilter(page, new SysOperLogQueryVo(), DataScope.unrestricted());

        String sql = capturedSql();
        int createTime = sql.indexOf("create_time DESC");
        int id = sql.indexOf("id DESC");
        assertTrue(createTime >= 0, "missing create_time DESC in " + sql);
        assertTrue(id > createTime, "missing id DESC tie-breaker after create_time in " + sql);
    }

    @Test
    void visibleDeptScopeUsesTheDeptAndOperColumns() {
        Page<SysOperLog> page = new Page<>(1, 10);
        when(operLogMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(page);

        repository.pageByFilter(page, new SysOperLogQueryVo(), DataScope.of(Set.of(81L, 82L), 184L));

        String sql = capturedSql();
        assertTrue(sql.contains("dept_id IN"), "department column must be dept_id in " + sql);
        assertTrue(sql.contains("oper_id ="), "self column must be oper_id in " + sql);
    }

    @Test
    void anEmptyScopeIsZeroRowsNotEverything() {
        Page<SysOperLog> page = new Page<>(1, 10);
        when(operLogMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(page);

        repository.pageByFilter(page, new SysOperLogQueryVo(), DataScope.of(Set.of(), null));

        assertTrue(capturedSql().contains("1 = 0"), "empty scope must become 1 = 0");
    }

    private String capturedSql() {
        ArgumentCaptor<Wrapper<SysOperLog>> wrapper = ArgumentCaptor.forClass(Wrapper.class);
        verify(operLogMapper).selectPage(any(Page.class), wrapper.capture());
        return wrapper.getValue().getSqlSegment();
    }
}
