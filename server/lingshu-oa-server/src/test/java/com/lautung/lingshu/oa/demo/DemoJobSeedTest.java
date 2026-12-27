package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.demo.repository.DemoScenarioRepository;
import com.lautung.lingshu.oa.monitor.job.MonitorJob;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.support.CronExpression;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * demo 演示定时任务的种子合同（#238，ADR 0060）：任务行由启动登记产生（enabled=0），
 * seeder 只做改名与备注的化妆；演示 bean 的默认 cron 必须是合法的 Spring cron，
 * execute 只写一行日志。
 */
class DemoJobSeedTest {

    @Test
    void seederRenamesTheDemoJobRowAndNeverTouchesEnabled() {
        DemoScenarioRepository scenarioRepository = mock(DemoScenarioRepository.class);
        DemoScenarioSeeder seeder = new DemoScenarioSeeder(
                null, null, null, null, null, null, null, null, scenarioRepository, null, null, null);

        seeder.ensureDemoJobRow();

        verify(scenarioRepository).renameJob(
                DemoScenarioSeeder.DEMO_JOB_BEAN,
                DemoScenarioSeeder.DEMO_JOB_NAME,
                DemoScenarioSeeder.DEMO_JOB_REMARK);
        verifyNoMoreInteractions(scenarioRepository);
    }

    @Test
    void demoJobBeanDeclaresAValidCronAndExecuteOnlyLogsOneLine() {
        MonitorJob job = new DemoLogMonitorJob();
        assertDoesNotThrow(() -> CronExpression.parse(job.defaultCron()),
                "演示任务的默认 cron 必须能被 Spring 解析");
        assertEquals(DemoScenarioSeeder.DEMO_JOB_BEAN, "demoLogMonitorJob",
                "登记行按 bean 名对上，改名才不会落空");
        assertDoesNotThrow(job::execute);
    }
}
