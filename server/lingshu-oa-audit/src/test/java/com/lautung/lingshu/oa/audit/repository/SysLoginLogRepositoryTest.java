package com.lautung.lingshu.oa.audit.repository;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.audit.entity.SysLoginLog;
import com.lautung.lingshu.oa.audit.mapper.SysLoginLogMapper;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.system.SysLoginLogQueryVo;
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
 * 登录日志 Repository 的 Wrapper 纪律（ADR 0045/0057，#216；#448 从 service 单测迁入）：
 * 排序带 id 定序、数据范围落在 {@code dept_id}/{@code user_id}、空集是零行。
 */
class SysLoginLogRepositoryTest {

    private final SysLoginLogMapper loginLogMapper = mock(SysLoginLogMapper.class);

    private final SysLoginLogRepository repository = new SysLoginLogRepository();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(repository, "baseMapper", loginLogMapper);
    }

    @BeforeAll
    static void initTableMetadata() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysLoginLog.class);
    }

    @Test
    void pageOrdersByCreateTimeThenId() {
        Page<SysLoginLog> page = new Page<>(1, 10);
        when(loginLogMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(page);

        repository.pageByFilter(page, new SysLoginLogQueryVo(), DataScope.unrestricted());

        String sql = capturedSql();
        int createTime = sql.indexOf("create_time DESC");
        int id = sql.indexOf("id DESC");
        assertTrue(createTime >= 0, "missing create_time DESC in " + sql);
        assertTrue(id > createTime, "missing id DESC tie-breaker after create_time in " + sql);
    }

    @Test
    void visibleDeptScopeUsesTheDeptAndUserColumns() {
        Page<SysLoginLog> page = new Page<>(1, 10);
        when(loginLogMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(page);

        repository.pageByFilter(page, new SysLoginLogQueryVo(), DataScope.of(Set.of(81L, 82L), 184L));

        String sql = capturedSql();
        assertTrue(sql.contains("dept_id IN"), "department column must be dept_id in " + sql);
        assertTrue(sql.contains("user_id ="), "self column must be user_id in " + sql);
    }

    @Test
    void anEmptyScopeIsZeroRowsNotEverything() {
        Page<SysLoginLog> page = new Page<>(1, 10);
        when(loginLogMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(page);

        repository.pageByFilter(page, new SysLoginLogQueryVo(), DataScope.of(Set.of(), null));

        assertTrue(capturedSql().contains("1 = 0"), "empty scope must become 1 = 0");
    }

    private String capturedSql() {
        ArgumentCaptor<Wrapper<SysLoginLog>> wrapper = ArgumentCaptor.forClass(Wrapper.class);
        verify(loginLogMapper).selectPage(any(Page.class), wrapper.capture());
        return wrapper.getValue().getSqlSegment();
    }
}
