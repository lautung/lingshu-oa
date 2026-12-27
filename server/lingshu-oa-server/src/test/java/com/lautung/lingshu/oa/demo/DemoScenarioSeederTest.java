package com.lautung.lingshu.oa.demo;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.demo.repository.DemoScenarioRepository;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.repository.AttachmentRepository;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.storage.StorageS3Properties;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DemoScenarioSeeder#run} 合同（#485）：演示结束场景审批查找 Bob 待办时必须全量翻页，
 * 不能只看第 1 页 100 条。
 */
class DemoScenarioSeederTest {

    private static final long TEMPLATE_ID = 3L;
    private static final long PENDING_PROCESS_ID = 201L;
    private static final long ENDED_PROCESS_ID = 202L;

    private final Approval approval = mock(Approval.class);
    private final ApprovalListReader approvalListReader = mock(ApprovalListReader.class);
    private final DemoApprovalPublisher demoApprovalPublisher = mock(DemoApprovalPublisher.class);
    private final DemoScheduleSeeder demoScheduleSeeder = mock(DemoScheduleSeeder.class);
    private final DemoHrSeeder demoHrSeeder = mock(DemoHrSeeder.class);
    private final DemoAttendanceSeeder demoAttendanceSeeder = mock(DemoAttendanceSeeder.class);
    private final DemoExpenseSeeder demoExpenseSeeder = mock(DemoExpenseSeeder.class);
    private final SysUserService userService = mock(SysUserService.class);
    private final DemoScenarioRepository scenarioRepository = mock(DemoScenarioRepository.class);
    private final AttachmentRepository attachmentRepository = mock(AttachmentRepository.class);
    private final S3Client s3Client = mock(S3Client.class);
    private final StorageS3Properties s3Properties = new StorageS3Properties();

    private SysUser alice;
    private SysUser bob;
    private DemoScenarioSeeder seeder;

    @BeforeEach
    void setUp() {
        alice = user(101L, "alice");
        bob = user(102L, "bob");

        ProcessTemplate template = new ProcessTemplate();
        template.setId(TEMPLATE_ID);
        template.setProcessTypeId(10L);
        when(demoApprovalPublisher.ensurePublished()).thenReturn(template);
        when(userService.getUserByUserName("alice")).thenReturn(alice);
        when(userService.getUserByUserName("bob")).thenReturn(bob);

        Process pending = process(PENDING_PROCESS_ID, 2);
        Process ended = process(ENDED_PROCESS_ID, 1);
        when(scenarioRepository.findScenario(alice.getId(), TEMPLATE_ID, "demo-pending"))
                .thenReturn(pending);
        when(scenarioRepository.findScenario(alice.getId(), TEMPLATE_ID, "demo-ended"))
                .thenReturn(ended);
        when(attachmentRepository.existsAttached(PENDING_PROCESS_ID)).thenReturn(true);
        when(approvalListReader.processed(any(), eq(bob))).thenReturn(new Page<>());
        when(approvalListReader.pending(argThat(page -> page != null && page.getSize() == 50), eq(bob)))
                .thenReturn(new Page<>());

        seeder = new DemoScenarioSeeder(
                approval,
                approvalListReader,
                demoApprovalPublisher,
                demoScheduleSeeder,
                demoHrSeeder,
                demoAttendanceSeeder,
                demoExpenseSeeder,
                userService,
                scenarioRepository,
                attachmentRepository,
                s3Client,
                s3Properties);
    }

    @Test
    void completesEndedScenarioWhenBobTaskIsOnSecondPendingPage() {
        List<ProcessVo> page1Records = unrelatedTasks(1000L, 100);
        ProcessVo target = task(ENDED_PROCESS_ID, "task-ended-202");

        when(approvalListReader.pending(
                argThat(page -> page != null && page.getCurrent() == 1 && page.getSize() == 100),
                eq(bob)))
                .thenReturn(page(1, 100, 101L, page1Records));
        when(approvalListReader.pending(
                argThat(page -> page != null && page.getCurrent() == 2 && page.getSize() == 100),
                eq(bob)))
                .thenReturn(page(2, 100, 101L, List.of(target)));

        seeder.run(null);

        verify(demoAttendanceSeeder).seed();
        verify(demoExpenseSeeder).seed();
        verify(approval).approve(eq(bob), argThat(decision ->
                decision != null
                        && Long.valueOf(ENDED_PROCESS_ID).equals(decision.getProcessId())
                        && "task-ended-202".equals(decision.getTaskId())
                        && Integer.valueOf(1).equals(decision.getStatus())));
    }

    @Test
    void failsClearlyWhenBobTaskIsAbsentAcrossAllPendingPages() {
        when(approvalListReader.pending(
                argThat(page -> page != null && page.getCurrent() == 1 && page.getSize() == 100),
                eq(bob)))
                .thenReturn(page(1, 100, 120L, unrelatedTasks(1000L, 100)));
        when(approvalListReader.pending(
                argThat(page -> page != null && page.getCurrent() == 2 && page.getSize() == 100),
                eq(bob)))
                .thenReturn(page(2, 100, 120L, unrelatedTasks(2000L, 20)));

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> seeder.run(null));

        assertEquals("Bob 未收到演示审批任务", ex.getMessage());
        verify(approval, never()).approve(any(), any());
    }

    private static SysUser user(Long id, String username) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setStatus(1);
        return user;
    }

    private static Process process(Long id, int status) {
        Process process = new Process();
        process.setId(id);
        process.setStatus(status);
        return process;
    }

    private static List<ProcessVo> unrelatedTasks(long startId, int count) {
        List<ProcessVo> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(task(startId + i, "task-" + (startId + i)));
        }
        return list;
    }

    private static ProcessVo task(Long processId, String taskId) {
        ProcessVo vo = new ProcessVo();
        vo.setId(processId);
        vo.setTaskId(taskId);
        return vo;
    }

    private static IPage<ProcessVo> page(long current, long size, long total, List<ProcessVo> records) {
        Page<ProcessVo> page = new Page<>(current, size, total);
        page.setRecords(records);
        return page;
    }
}
