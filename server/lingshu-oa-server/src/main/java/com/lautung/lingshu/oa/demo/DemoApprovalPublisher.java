package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.demo.repository.DemoApprovalRepository;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

/**
 * 演示审批模板的发布只在演示初始化时发生：迁移种下的是未发布模板，
 * 这里补上流程产物并走正常发布流程，让发布记录与引擎部署一起产生。
 * 模板已发布（无论来自上一次启动还是人工发布）时只读检查，不重复发布。
 *
 * <p>#284 起同一形状也服务考勤域的两份业务模板（请假/加班），#380 起再服务人事域的两份
 * （调岗/离职），#392 起再服务日程域的会议室预约：审批人规则由演示迁移种成部门负责人，发布时随产物冻结成 sidecar，
 * 任务创建按发起人部门解析。通用演示模板的发布行为保持不变。
 */
@Component
@Profile("demo")
public class DemoApprovalPublisher {

    static final String PROCESS_DEFINITION_KEY = "demoApproval";
    static final String ATTENDANCE_LEAVE_KEY = "attendanceLeave";
    static final String ATTENDANCE_OVERTIME_KEY = "attendanceOvertime";
    static final String HR_TRANSFER_KEY = "hrTransfer";
    static final String HR_RESIGN_KEY = "hrResign";
    static final String EXPENSE_CLAIM_KEY = "expenseClaim";
    static final String SCHEDULE_BOOKING_KEY = "scheduleBooking";

    private static final Logger log = LoggerFactory.getLogger(DemoApprovalPublisher.class);

    private final ApprovalTemplate templateService;
    private final ProcessDefinitionStorage storage;
    private final DemoApprovalRepository approvalRepository;

    public DemoApprovalPublisher(
            ApprovalTemplate templateService,
            ProcessDefinitionStorage storage,
            DemoApprovalRepository approvalRepository) {
        this.templateService = templateService;
        this.storage = storage;
        this.approvalRepository = approvalRepository;
    }

    /** Returns the published and startable demo template, or null when the demo cannot be seeded. */
    ProcessTemplate ensurePublished() {
        return ensurePublished(PROCESS_DEFINITION_KEY,
                DemoApprovalArtifact.ARCHIVE_NAME, DemoApprovalArtifact.BPMN_RESOURCE);
    }

    /**
     * 发布考勤域的两份业务模板。单份失败只记日志并继续：演示审批场景不依赖它们，
     * 让演示栈仍能起来，考勤办事路径会在第一次提交时给出明确的模板不可发起文案。
     */
    void ensureAttendancePublished() {
        ensurePublished(ATTENDANCE_LEAVE_KEY,
                DemoApprovalArtifact.ATTENDANCE_LEAVE_ARCHIVE_NAME,
                DemoApprovalArtifact.ATTENDANCE_LEAVE_BPMN_RESOURCE);
        ensurePublished(ATTENDANCE_OVERTIME_KEY,
                DemoApprovalArtifact.ATTENDANCE_OVERTIME_ARCHIVE_NAME,
                DemoApprovalArtifact.ATTENDANCE_OVERTIME_BPMN_RESOURCE);
    }

    /**
     * 发布人事域的两份业务模板（#380）。单份失败只记日志并继续：演示栈仍能起来，
     * 人事办事路径会在第一次提交时给出明确的模板不可发起文案。
     */
    void ensureHrPublished() {
        ensurePublished(HR_TRANSFER_KEY,
                DemoApprovalArtifact.HR_TRANSFER_ARCHIVE_NAME,
                DemoApprovalArtifact.HR_TRANSFER_BPMN_RESOURCE);
        ensurePublished(HR_RESIGN_KEY,
                DemoApprovalArtifact.HR_RESIGN_ARCHIVE_NAME,
                DemoApprovalArtifact.HR_RESIGN_BPMN_RESOURCE);
    }

    /** 发布报销域的审批模板（#387）：单份失败只记日志并继续，报销提交时会给出明确文案。 */
    void ensureExpensePublished() {
        ensurePublished(EXPENSE_CLAIM_KEY,
                DemoApprovalArtifact.EXPENSE_CLAIM_ARCHIVE_NAME,
                DemoApprovalArtifact.EXPENSE_CLAIM_BPMN_RESOURCE);
    }

    /**
     * 发布日程域的会议室预约模板（#392）。失败只记日志并继续：演示栈仍能起来，
     * 需审批的会议室第一次提交时给出明确的模板不可发起文案。
     */
    void ensureSchedulePublished() {
        ensurePublished(SCHEDULE_BOOKING_KEY,
                DemoApprovalArtifact.SCHEDULE_BOOKING_ARCHIVE_NAME,
                DemoApprovalArtifact.SCHEDULE_BOOKING_BPMN_RESOURCE);
    }

    private ProcessTemplate ensurePublished(
            String processDefinitionKey, String archiveName, String bpmnResource) {
        try {
            List<Long> templateIds =
                    approvalRepository.findProcessTemplateIdsByDefinitionKey(processDefinitionKey);
            if (templateIds.size() != 1) {
                log.warn("Compose 演示审批模板不唯一或不存在，跳过演示审批写入: key={}",
                        processDefinitionKey);
                return null;
            }
            Long templateId = templateIds.get(0);
            ProcessTemplate template = templateService.read(templateId);
            if (template == null) {
                log.warn("Compose 演示审批模板不存在，跳过演示审批写入: key={}", processDefinitionKey);
                return null;
            }
            if (templateService.canWrite(templateId)) {
                publish(template, archiveName, bpmnResource);
            }

            ProcessTemplate published =
                    templateService.findUniquePublishedByProcessDefinitionKey(processDefinitionKey);
            if (published == null || !Boolean.TRUE.equals(published.getAvailableForInitiation())) {
                log.warn("Compose 演示审批模板不可发起，保留只读状态并跳过演示审批写入: key={} {}；"
                                + "若演示数据卷早于本次修复，执行 docker compose down -v 后重启",
                        processDefinitionKey,
                        published == null ? "已发布模板不唯一或不存在" : published.getAvailabilityMessage());
                return null;
            }
            return published;
        } catch (RuntimeException e) {
            log.warn("Compose 演示审批模板发布失败，跳过并继续启动: key={} reason={}",
                    processDefinitionKey, e.getMessage(), e);
            return null;
        }
    }

    private void publish(ProcessTemplate template, String archiveName, String bpmnResource) {
        ProcessDefinitionStorage.UploadedProcessDefinition artifact;
        try {
            artifact = storage.store(archiveName, DemoApprovalArtifact.zip(bpmnResource));
        } catch (IOException e) {
            throw new IllegalStateException("写入演示流程 zip 失败: " + bpmnResource, e);
        }
        template.setProcessDefinitionKey(artifact.processDefinitionKey());
        template.setProcessDefinitionPath(artifact.processDefinitionPath());
        templateService.saveUnpublished(template);
        templateService.publish(template.getId(), template.getRevision());
        log.info("Compose 演示审批模板已发布 key={} path={} sha256={}",
                artifact.processDefinitionKey(), artifact.processDefinitionPath(), artifact.sha256());
    }
}
