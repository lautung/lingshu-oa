package com.lautung.lingshu.oa.monitor.service;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.monitor.SysJob;
import com.lautung.lingshu.oa.monitor.job.MonitorJob;
import com.lautung.lingshu.oa.monitor.repository.SysJobLogRepository;
import com.lautung.lingshu.oa.monitor.repository.SysJobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MonitorJobSchedulerTest {

    @Test
    void contextCloseCancelsScheduledFuturesAndRejectsPostShutdownScheduling() {
        SysJobRepository jobRepository = mock(SysJobRepository.class);
        SysJobLogRepository jobLogRepository = mock(SysJobLogRepository.class);
        MonitorJob probeJob = new MonitorJob() {
            @Override
            public String defaultCron() {
                return "0 0 3 * * ?";
            }

            @Override
            public void execute() {
            }
        };

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean("probeJob", MonitorJob.class, () -> probeJob);
            context.registerBean(MonitorJobScheduler.class,
                    () -> new MonitorJobScheduler(jobRepository, jobLogRepository, context));
            context.refresh();

            MonitorJobScheduler scheduler = context.getBean(MonitorJobScheduler.class);
            SysJob job = enabledJob(1L, "probeJob", "0 0 3 * * ?");
            scheduler.apply(job);
            assertTrue(scheduler.isScheduled(1L));

            context.close();

            assertTrue(scheduler.isShutdown(), "应用关闭后应释放调度器线程池");
            assertFalse(scheduler.isScheduled(1L), "应用关闭后应取消所有已调度未来");
            assertEquals(0, scheduler.scheduledTaskCount(), "应用关闭后调度队列应清空");
            scheduler.apply(job);
            assertFalse(scheduler.isScheduled(1L), "调度器关闭后不得再接受新调度");
            BusinessException error = assertThrows(BusinessException.class, () -> scheduler.runNow(1L));
            assertEquals(201, error.getCode());
        }
    }

    @Test
    void concurrentApplyForSameJobLeavesSingleActiveFutureWithoutOrphans() throws Exception {
        SysJobRepository jobRepository = mock(SysJobRepository.class);
        SysJobLogRepository jobLogRepository = mock(SysJobLogRepository.class);
        ApplicationContext applicationContext = mock(ApplicationContext.class);
        MonitorJob probeJob = new MonitorJob() {
            @Override
            public String defaultCron() {
                return "0 0 3 * * ?";
            }

            @Override
            public void execute() {
            }
        };

        CountDownLatch thread1InApply = new CountDownLatch(1);
        CountDownLatch releaseThread1 = new CountDownLatch(1);
        AtomicInteger lookupCalls = new AtomicInteger();
        when(applicationContext.getBeansOfType(MonitorJob.class)).thenAnswer(invocation -> {
            if (lookupCalls.incrementAndGet() == 1) {
                thread1InApply.countDown();
                assertTrue(releaseThread1.await(5, TimeUnit.SECONDS));
            }
            return Map.of("probeJob", probeJob);
        });

        MonitorJobScheduler scheduler = new MonitorJobScheduler(jobRepository, jobLogRepository, applicationContext);
        try {
            SysJob enabledJob = enabledJob(1L, "probeJob", "0 0 3 * * ?");
            Thread t1 = new Thread(() -> scheduler.apply(enabledJob), "apply-t1");
            CountDownLatch t2Done = new CountDownLatch(1);
            Thread t2 = new Thread(() -> {
                try {
                    scheduler.apply(enabledJob);
                } finally {
                    t2Done.countDown();
                }
            }, "apply-t2");

            t1.start();
            assertTrue(thread1InApply.await(5, TimeUnit.SECONDS));
            t2.start();

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (t2Done.getCount() > 0 && t2.getState() != Thread.State.BLOCKED) {
                assertTrue(System.nanoTime() < deadline, "t2 应在等待并发竞争或锁释放");
                Thread.onSpinWait();
            }

            releaseThread1.countDown();
            t1.join(5_000);
            t2.join(5_000);
            assertFalse(t1.isAlive());
            assertFalse(t2.isAlive());

            assertTrue(scheduler.isScheduled(1L));
            assertEquals(1, scheduler.scheduledTaskCount(), "并发重排同一任务不得遗留多余 future");

            SysJob disabledJob = enabledJob(1L, "probeJob", "0 0 3 * * ?");
            disabledJob.setEnabled(SysJob.ENABLED_OFF);
            scheduler.apply(disabledJob);
            assertFalse(scheduler.isScheduled(1L));
            assertEquals(0, scheduler.scheduledTaskCount(), "停用后应取消全部调度 future，不留孤儿任务");
        } finally {
            releaseThread1.countDown();
            scheduler.destroy();
        }
    }

    @Test
    void runNowRejectsWithBusiness201WhenManualQueueIsFullAndRecoversAfterDrain() throws Exception {
        SysJobRepository jobRepository = mock(SysJobRepository.class);
        SysJobLogRepository jobLogRepository = mock(SysJobLogRepository.class);
        ApplicationContext applicationContext = mock(ApplicationContext.class);

        int workerCount = 2;
        int queueCapacity = 32;
        CountDownLatch workersEntered = new CountDownLatch(workerCount);
        CountDownLatch releaseWorkers = new CountDownLatch(1);
        CountDownLatch allFinished = new CountDownLatch(workerCount + queueCapacity);
        MonitorJob blockingJob = new MonitorJob() {
            @Override
            public String defaultCron() {
                return "0 0 3 * * ?";
            }

            @Override
            public void execute() {
                workersEntered.countDown();
                try {
                    releaseWorkers.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    allFinished.countDown();
                }
            }
        };

        SysJob job = enabledJob(1L, "blockingJob", "0 0 3 * * ?");
        job.setConcurrency(SysJob.CONCURRENCY_ALLOW);
        when(jobRepository.getById(1L)).thenReturn(job);
        when(applicationContext.getBeansOfType(MonitorJob.class)).thenReturn(Map.of("blockingJob", blockingJob));

        MonitorJobScheduler scheduler = new MonitorJobScheduler(jobRepository, jobLogRepository, applicationContext);
        try {
            for (int i = 0; i < workerCount; i++) {
                scheduler.runNow(1L);
            }
            assertTrue(workersEntered.await(5, TimeUnit.SECONDS), "工作线程应已占满手动执行池");

            for (int i = 0; i < queueCapacity; i++) {
                scheduler.runNow(1L);
            }

            BusinessException fullError = assertThrows(BusinessException.class, () -> scheduler.runNow(1L),
                    "手动执行队列已满时应以 201 拒绝");
            assertEquals(201, fullError.getCode());

            releaseWorkers.countDown();
            assertTrue(allFinished.await(5, TimeUnit.SECONDS), "排队任务应在释放后正常完成");
        } finally {
            releaseWorkers.countDown();
            scheduler.destroy();
        }
    }

    private static SysJob enabledJob(Long id, String beanName, String cron) {
        SysJob job = new SysJob();
        job.setId(id);
        job.setName(beanName);
        job.setBeanName(beanName);
        job.setCron(cron);
        job.setEnabled(SysJob.ENABLED_ON);
        job.setConcurrency(SysJob.CONCURRENCY_FORBID);
        return job;
    }
}
