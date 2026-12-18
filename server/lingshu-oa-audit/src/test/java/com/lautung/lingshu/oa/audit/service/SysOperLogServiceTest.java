package com.lautung.lingshu.oa.audit.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.audit.entity.SysOperLog;
import com.lautung.lingshu.oa.audit.repository.SysOperLogRepository;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.system.SysOperLogQueryVo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 操作日志查询面（#448 四层化）：service 经 Repository 语义方法委托；排序与过滤
 * 的 Wrapper 纪律在 {@link com.lautung.lingshu.oa.audit.repository.SysOperLogRepositoryTest} 钉住。
 */
class SysOperLogServiceTest {

    private final SysOperLogRepository operLogRepository = mock(SysOperLogRepository.class);

    private final SysOperLogService service = new SysOperLogService(operLogRepository);

    @Test
    void pageDelegatesFiltersAndScopeToRepository() {
        Page<SysOperLog> page = new Page<>(1, 10);
        SysOperLogQueryVo query = new SysOperLogQueryVo();
        query.setOperId(301L);
        DataScope scope = DataScope.unrestricted();
        Page<SysOperLog> expected = new Page<>(1, 10, 1);
        when(operLogRepository.pageByFilter(page, query, scope)).thenReturn(expected);

        assertSame(expected, service.page(page, query, scope));
        verify(operLogRepository).pageByFilter(page, query, scope);
    }
}
