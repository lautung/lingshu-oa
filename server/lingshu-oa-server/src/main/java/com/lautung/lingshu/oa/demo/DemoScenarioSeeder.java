package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.demo.repository.DemoScenarioRepository;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.repository.AttachmentRepository;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import com.lautung.lingshu.oa.storage.StorageS3Properties;

import java.nio.charset.StandardCharsets;
import java.util.List;

@Component
@Profile("demo")
public class DemoScenarioSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoScenarioSeeder.class);
    private static final String ATTACHMENT_CONTENT = "Compose 演示附件：请假申请说明。\n";
    private static final int PENDING_PAGE_SIZE = 100;

    /** 演示定时任务（#238）：行由启动登记产生（disabled），这里只做改名与备注的化妆。 */
    public static final String DEMO_JOB_BEAN = "demoLogMonitorJob";
    public static final String DEMO_JOB_NAME = "演示：示例日志任务";
    public static final String DEMO_JOB_REMARK = "演示用，默认停用；在页面上手动执行一次即可看到执行记录。";

    private final Approval approval;
    private final ApprovalListReader approvalListReader;
    private final DemoApprovalPublisher demoApprovalPublisher;

    private final DemoScheduleSeeder demoScheduleSeeder;
    private final DemoHrSeeder demoHrSeeder;
    private final DemoAttendanceSeeder demoAttendanceSeeder;
    private final DemoExpenseSeeder demoExpenseSeeder;
    private final SysUserService userService;
    private final DemoScenarioRepository scenarioRepository;
    private final AttachmentRepository attachmentRepository;
    private final S3Client s3Client;
    private final StorageS3Properties s3Properties;

    public DemoScenarioSeeder(
            Approval approval,
            ApprovalListReader approvalListReader,
            DemoApprovalPublisher demoApprovalPublisher,
            DemoScheduleSeeder demoScheduleSeeder,
            DemoHrSeeder demoHrSeeder,
            DemoAttendanceSeeder demoAttendanceSeeder,
            DemoExpenseSeeder demoExpenseSeeder,
            SysUserService userService,
            DemoScenarioRepository scenarioRepository,
            AttachmentRepository attachmentRepository,
            S3Client attachmentS3Client,
            StorageS3Properties s3Properties) {
        this.approval = approval;
        this.approvalListReader = approvalListReader;
        this.demoApprovalPublisher = demoApprovalPublisher;
        this.demoScheduleSeeder = demoScheduleSeeder;
        this.demoHrSeeder = demoHrSeeder;
        this.demoAttendanceSeeder = demoAttendanceSeeder;
        this.demoExpenseSeeder = demoExpenseSeeder;
        this.userService = userService;
        this.scenarioRepository = scenarioRepository;
        this.attachmentRepository = attachmentRepository;
        this.s3Client = attachmentS3Client;
        this.s3Properties = s3Properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        ensureDemoJobRow();
        demoApprovalPublisher.ensureAttendancePublished();
        demoApprovalPublisher.ensureHrPublished();
        demoApprovalPublisher.ensureExpensePublished();
        demoApprovalPublisher.ensureSchedulePublished();
        // 人事、考勤节假日与报销演示种子的日期随时间漂移（#407/#489），每次启动按运行期重锚/补齐。
        demoHrSeeder.seed();
        demoAttendanceSeeder.seed();
        demoExpenseSeeder.seed();
        // 日程演示在审批模板发布之后落：需审批的会议室要靠模板才能起审批，
        // 但 seed() 自身失败只记日志，不会阻断下面的通用演示审批。
        demoScheduleSeeder.seed();
        ProcessTemplate template = demoApprovalPublisher.ensurePublished();
        if (template == null) {
            return;
        }
        SysUser alice = requireUser("alice");
        SysUser bob = requireUser("bob");

        Process pending = findScenario(alice.getId(), template.getId(), "demo-pending");
        if (pending == null) {
            approval.startUp(alice, form(template, "demo-pending", "待处理演示：请假两天", 2));
            pending = requireScenario(alice.getId(), template.getId(), "demo-pending");
        }
        ensureAttachment(alice, pending);

        Process ended = findScenario(alice.getId(), template.getId(), "demo-ended");
        if (ended == null) {
            approval.startUp(alice, form(template, "demo-ended", "已结束演示：请假一天", 1));
            ended = requireScenario(alice.getId(), template.getId(), "demo-ended");
        }
        completeForBob(bob, ended);

        long pendingCount = approvalListReader.pending(new Page<>(1, 50), bob).getTotal();
        long processedCount = approvalListReader.processed(new Page<>(1, 50), bob).getTotal();
        Long copiedCount = scenarioRepository.countCopiedProcessIdsForCarol();
        log.info("Compose 演示数据就绪 pending={} processed={} carolCopied={}",
                pendingCount, processedCount, copiedCount);
    }

    /**
     * 演示定时任务的行化妆：登记（{@code @Order} 取 {@code Ordered.HIGHEST_PRECEDENCE} 的调度器，先于本 seeder）已把
     * {@code demoLogMonitorJob} 种成 disabled 行，这里补上可读的名字与备注。
     * 只 UPDATE，不碰 enabled / cron / 并发。
     */
    public void ensureDemoJobRow() {
        scenarioRepository.renameJob(DEMO_JOB_BEAN, DEMO_JOB_NAME, DEMO_JOB_REMARK);
    }

    private SysUser requireUser(String username) {
        SysUser user = userService.getUserByUserName(username);
        if (user == null || user.getId() == null || !Integer.valueOf(1).equals(user.getStatus())) {
            throw new IllegalStateException("Compose 演示用户不可用: " + username);
        }
        return user;
    }

    private ProcessFormVo form(ProcessTemplate template, String scenario, String reason, int days) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(template.getId());
        form.setProcessTypeId(template.getProcessTypeId());
        form.setFormValues("{\"formData\":{\"reason\":\"" + reason + "\",\"days\":" + days
                + ",\"demoScenario\":\"" + scenario + "\"},\"formShowData\":{\"请假原因\":\""
                + reason + "\",\"请假天数\":" + days + "}}");
        return form;
    }

    private Process findScenario(Long userId, Long templateId, String scenario) {
        return scenarioRepository.findScenario(userId, templateId, scenario);
    }

    private Process requireScenario(Long userId, Long templateId, String scenario) {
        Process process = findScenario(userId, templateId, scenario);
        if (process == null) {
            throw new IllegalStateException("Compose 演示审批实例创建失败: " + scenario);
        }
        return process;
    }

    private void completeForBob(SysUser bob, Process process) {
        if (!Integer.valueOf(1).equals(process.getStatus())) {
            return;
        }
        ProcessVo task = findPendingTaskForBob(bob, process.getId());
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(process.getId());
        decision.setTaskId(task.getTaskId());
        decision.setStatus(1);
        approval.approve(bob, decision);
    }

    private ProcessVo findPendingTaskForBob(SysUser bob, Long processId) {
        for (int pageNo = 1; pageNo <= PageWindow.MAX_PAGE; pageNo++) {
            IPage<ProcessVo> page = approvalListReader.pending(
                    new Page<>(pageNo, PENDING_PAGE_SIZE), bob);
            List<ProcessVo> records = page == null || page.getRecords() == null
                    ? List.of()
                    : page.getRecords();
            for (ProcessVo item : records) {
                if (item != null && processId.equals(item.getId())) {
                    return item;
                }
            }
            if (records.size() < PENDING_PAGE_SIZE) {
                break;
            }
            long total = page.getTotal();
            if (total > 0 && (long) pageNo * PENDING_PAGE_SIZE >= total) {
                break;
            }
        }
        throw new IllegalStateException("Bob 未收到演示审批任务");
    }

    private void ensureAttachment(SysUser alice, Process process) {
        if (attachmentRepository.existsAttached(process.getId())) {
            return;
        }
        String objectKey = "attachments/demo-" + process.getId() + ".txt";
        byte[] content = ATTACHMENT_CONTENT.getBytes(StandardCharsets.UTF_8);
        s3Client.putObject(PutObjectRequest.builder()
                        .bucket(s3Properties.getBucket())
                        .key(objectKey)
                        .contentType("text/plain; charset=utf-8")
                        .build(),
                RequestBody.fromBytes(content));

        Attachment attachment = new Attachment();
        attachment.setProcessId(process.getId());
        attachment.setOwnerUserId(alice.getId());
        attachment.setStorageId("demo-" + process.getId());
        attachment.setObjectKey(objectKey);
        attachment.setFileName("请假说明.txt");
        attachment.setContentType("text/plain; charset=utf-8");
        attachment.setSizeBytes((long) content.length);
        attachment.setStatus(Attachment.ATTACHED);
        attachmentRepository.save(attachment);
    }
}
