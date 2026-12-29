package com.lautung.lingshu.oa.monitor.service;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.monitor.SysJob;
import com.lautung.lingshu.oa.monitor.repository.SysJobLogRepository;
import com.lautung.lingshu.oa.monitor.repository.SysJobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Optional;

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
        when(jobRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(existing));
        when(jobRepository.updateById(any(SysJob.class))).thenReturn(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.update(5L, new MonitorJobService.MonitorJobUpdateCommand(
                        null, 1, null, "并发已删")));

        assertEquals(201, error.getCode());
        assertEquals("任务不存在", error.getMessage());
        verify(scheduler, never()).apply(any());
    }

    @Test
    void updateDefersRescheduleUntilAfterTransactionCommitAndReloadsLatestRow() {
        SysJobRepository jobRepository = mock(SysJobRepository.class);
        SysJobLogRepository jobLogRepository = mock(SysJobLogRepository.class);
        MonitorJobScheduler scheduler = mock(MonitorJobScheduler.class);
        MonitorJobService service = new MonitorJobService(jobRepository, jobLogRepository, scheduler);

        SysJob locked = new SysJob();
        locked.setId(5L);
        locked.setCron("0 0 3 * * ?");
        locked.setEnabled(0);
        SysJob latestFromDb = new SysJob();
        latestFromDb.setId(5L);
        latestFromDb.setCron("0 0 6 * * ?");
        latestFromDb.setEnabled(1);

        when(jobRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(locked));
        when(jobRepository.getById(5L)).thenReturn(latestFromDb);
        when(jobRepository.updateById(any(SysJob.class))).thenReturn(true);

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.update(5L, new MonitorJobService.MonitorJobUpdateCommand(
                    "0 */10 * * * ?", 1, null, null));
            verify(scheduler, never()).apply(any());

            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(scheduler).apply(latestFromDb);
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }
}
