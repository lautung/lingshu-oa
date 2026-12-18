package com.lautung.lingshu.oa.audit.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.audit.entity.SysLoginLog;
import com.lautung.lingshu.oa.audit.repository.SysLoginLogRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.security.login.LoginAttemptLimiter;
import com.lautung.lingshu.oa.vo.system.SysLoginLogQueryVo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录日志查询面（#216；#448 四层化）：分页/数据范围/排序的 Wrapper 纪律在
 * {@link com.lautung.lingshu.oa.audit.repository.SysLoginLogRepositoryTest} 钉住；
 * 这里验证 service 经 Repository 语义方法委托，空账号不触发解锁。
 */
class SysLoginLogServiceTest {

    private final SysLoginLogRepository loginLogRepository = mock(SysLoginLogRepository.class);

    private final LoginAttemptLimiter loginAttemptLimiter = mock(LoginAttemptLimiter.class);

    private final SysLoginLogService service =
            new SysLoginLogService(loginLogRepository, loginAttemptLimiter);

    @Test
    void pageDelegatesFiltersAndScopeToRepository() {
        Page<SysLoginLog> page = new Page<>(1, 10);
        SysLoginLogQueryVo query = new SysLoginLogQueryVo();
        DataScope scope = DataScope.unrestricted();
        Page<SysLoginLog> expected = new Page<>(1, 10, 1);
        when(loginLogRepository.pageByFilter(page, query, scope)).thenReturn(expected);

        assertSame(expected, service.page(page, query, scope));
        verify(loginLogRepository).pageByFilter(page, query, scope);
    }

    @Test
    void unlockRejectsABlankUsernameWithTheNamedMessage() {
        for (String blank : new String[]{null, "", "   "}) {
            BusinessException error = assertThrows(BusinessException.class, () -> service.unlock(blank));
            assertEquals(201, error.getCode());
            assertEquals(SysLoginLogService.UNLOCK_USERNAME_REQUIRED, error.getMsg());
        }
        verify(loginAttemptLimiter, never()).unlockAccount(any());
    }
}
