package com.lautung.lingshu.oa.monitor.service;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.monitor.SysJob;
import com.lautung.lingshu.oa.monitor.repository.SysJobLogRepository;
import com.lautung.lingshu.oa.monitor.repository.SysJobRepository;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MonitorJobServiceTest {

    @Test
    void updateFailsExplicitlyWhenZeroRowsAffectedWithoutRescheduling() {
        SysJobRepository jobRepository = mock(SysJobRepository.class);
        SysJobLogRepository jobLogRepository = mock(SysJobLogRepository.class);
        MonitorJobScheduler scheduler = mock(MonitorJobScheduler.class);
        MonitorJobService service = new MonitorJobService(jobRepository, jobLogRepository, scheduler);

        SysJob existing = new SysJob();
        existing.setId(5L);
        when(jobRepository.getById(5L)).thenReturn(existing);
        when(jobRepository.updateById(any(SysJob.class))).thenReturn(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.update(5L, new MonitorJobService.MonitorJobUpdateCommand(
                        null, 1, null, "并发已删")));

        assertEquals(201, error.getCode());
        assertEquals("任务不存在", error.getMessage());
        verify(scheduler, never()).apply(any());
    }
}
