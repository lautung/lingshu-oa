package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.publication.ProcessTemplatePublishScheduleRunner;
import com.lautung.lingshu.oa.process.publication.ProcessTemplatePublishScheduleService;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessTemplatePublishScheduleRequest;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批二期 P5b（#604）：预约发布并在到期时复验。
 *
 * <p>覆盖：按 UTC+8 预约、锁定唯一未发布版本（预约期间禁止编辑/删除/发布/改规则/改用途）、
 * 取消后可编辑且修改后须重新完成校验、模拟与确认；到期复验通过才切换、失败保留原生效版本并
 * 记录原因与后台提醒、可重新安排；双实例并发只切换一次、取消后不执行、启停不变、在途按原版继续。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class TemplatePublishScheduleContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private ApprovalTemplate approvalTemplate;

    @Autowired
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private TaskService taskService;

    @Autowired
    private Approval approval;

    @Autowired
    private ProcessTemplatePublishScheduleRunner scheduleRunner;

    @Autowired
    private ProcessTemplatePublishScheduleService publishScheduleService;

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }

    @AfterEach
    void cleanup() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        jdbcTemplate.update("UPDATE sys_user SET status = 1, is_deleted = 0 WHERE id IN (2, 3, 4, 5)");
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM oa_process_template_publish_schedule");
        jdbcTemplate.update("DELETE FROM oa_process_template_simulation");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id >= 100");
    }

    @Test
    void scheduleRequiresFutureBusinessTimeAndLocksUnpublishedVersionUntilCancelled() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("预约发布锁定模板", "schedLockKey", "预约审批");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        ProcessTemplate v2 = approvalTemplate.createRevision(templateId);

        LocalDateTime tomorrowNoon = LocalDate.now().plusDays(1).atTime(12, 0);
        LocalDateTime yesterdayNoon = LocalDate.now().minusDays(1).atTime(12, 0);

        // 预约时间必须晚于当前业务时间（UTC+8）。
        scheduleExpecting(v2.getId(), v2.getRevision(), yesterdayNoon, "发布说明", List.of(),
                201, "预约发布时间必须晚于当前时间");
        // 发布说明必填且最多 500 字（与立即发布同一规则）。
        scheduleExpecting(v2.getId(), v2.getRevision(), tomorrowNoon, " ", List.of(),
                201, "发布说明不能为空");
        scheduleExpecting(v2.getId(), v2.getRevision(), tomorrowNoon, "长".repeat(501), List.of(),
                201, "发布说明过长");
        // 过期修订被拒。
        scheduleExpecting(v2.getId(), v2.getRevision() + 5, tomorrowNoon, "发布说明", List.of(),
                201, "审批模板已被其他管理员更新，请查看最新版后重试");
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process_template_publish_schedule"));

        // 预约成功：锁定未发布版本，记录预约人、时间、说明与状态。
        String scheduled = scheduleExpecting(v2.getId(), v2.getRevision(), tomorrowNoon,
                "双十一制度切换", List.of(), 200, null);
        JsonNode schedule = objectMapper.readTree(scheduled).path("data");
        assertEquals("PENDING", schedule.path("status").asText());
        assertEquals(tomorrowNoon.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")),
                schedule.path("scheduledAt").asText());
        assertEquals("双十一制度切换", schedule.path("releaseNote").asText());
        assertEquals(1L, schedule.path("operatorId").asLong());
        long scheduleId = schedule.path("id").asLong();

        // 同一版本只允许一条待执行预约。
        scheduleExpecting(v2.getId(), v2.getRevision(), tomorrowNoon, "再次预约", List.of(),
                201, "模板已预约发布，请先取消原预约");

        // 预约期间锁定：编辑、删除、立即发布、审批人规则、用途变更均被拒绝。
        updateExpecting(v2.getId(), v2.getRevision(), "改名", 201, "模板已预约发布，取消预约后才能修改");
        mockMvc.perform(delete("/admin/process/processTemplate/remove/" + v2.getId())
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("模板已预约发布，取消预约后才能修改"));
        publishExpecting(v2.getId(), v2.getRevision(), 201, "模板已预约发布，请先取消预约或等待到期发布");
        mockMvc.perform(put("/admin/process/processTemplate/approverRules/" + v2.getId())
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("模板已预约发布，取消预约后才能修改"));
        mockMvc.perform(put("/admin/process/processTemplate/purpose/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "purpose", "GENERAL", "businessType", ""))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("模板已预约发布，取消预约后才能修改用途"));
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process_template_publication WHERE process_template_id = " + v2.getId()));
        assertEquals(v1.getId(), currentVersionId(templateId));

        // 模板详情与版本行带预约状态（后台可见），预约查询接口返回同一行。
        String detail = mockMvc.perform(get("/admin/process/processTemplate/template/" + templateId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.publishSchedule.status").value("PENDING"))
                .andExpect(jsonPath("$.data.publishSchedule.id").value(scheduleId))
                .andExpect(jsonPath("$.data.versions[1].publishSchedule.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        assertNotNull(objectMapper.readTree(detail).path("data").path("publishSchedule"));
        mockMvc.perform(get("/admin/process/processTemplate/schedule/" + v2.getId())
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(scheduleId))
                .andExpect(jsonPath("$.data.status").value("PENDING"));

        // 取消预约后解除锁定，版本恢复可编辑。
        mockMvc.perform(post("/admin/process/processTemplate/schedule/" + v2.getId() + "/cancel")
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        mockMvc.perform(get("/admin/process/processTemplate/schedule/" + v2.getId())
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        // 已取消（无待执行预约）时再次取消被拒。
        mockMvc.perform(post("/admin/process/processTemplate/schedule/" + v2.getId() + "/cancel")
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("当前没有可取消的预约发布"));

        updateExpecting(v2.getId(), v2.getRevision(), "取消后可编辑", 200, null);
        // 修改后修订递增，再次预约必须携带最新修订。
        scheduleExpecting(v2.getId(), v2.getRevision(), tomorrowNoon, "重新预约", List.of(),
                201, "审批模板已被其他管理员更新，请查看最新版后重试");
        scheduleExpecting(v2.getId(), v2.getRevision() + 1, tomorrowNoon, "重新预约", List.of(),
                200, null);
    }

    @Test
    void lateSaveCannotOverwriteVersionLockedByPendingSchedule() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("预约锁定迟到写入模板", "schedLateKey", "预约审批");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        ProcessTemplate v2 = approvalTemplate.createRevision(v1.getTemplateId());
        LocalDateTime tomorrowNoon = LocalDate.now().plusDays(1).atTime(12, 0);
        scheduleExpecting(v2.getId(), v2.getRevision(), tomorrowNoon, "锁定说明", List.of(),
                200, null);
        int revisionBefore = v2.getRevision();

        // 另一窗口尚未得知预约、携带当前修订的迟到保存必须被锁定拒绝且不改动内容与修订。
        updateExpecting(v2.getId(), revisionBefore, "迟到写入", 201,
                "模板已预约发布，取消预约后才能修改");
        assertEquals("预约锁定迟到写入模板", jdbcTemplate.queryForObject(
                "SELECT name FROM oa_process_template WHERE id = ?", String.class, v2.getId()));
        assertEquals(revisionBefore, jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, v2.getId()));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_template_publish_schedule "
                + "WHERE process_template_id = " + v2.getId() + " AND status = 'PENDING'"));

        // 取消预约后锁定解除，原修订可正常保存。
        mockMvc.perform(post("/admin/process/processTemplate/schedule/" + v2.getId() + "/cancel")
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        updateExpecting(v2.getId(), revisionBefore, "取消后写入", 200, null);
        assertEquals("取消后写入", jdbcTemplate.queryForObject(
                "SELECT name FROM oa_process_template WHERE id = ?", String.class, v2.getId()));
        assertEquals(revisionBefore + 1, jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, v2.getId()));
    }

    @Test
    void concurrentSaveAndScheduleOnlyOneWinsAndLockedContentIsNotOverwritten() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("并发预约保存模板", "schedRaceSaveKey", "预约审批");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        ProcessTemplate v2 = approvalTemplate.createRevision(v1.getTemplateId());
        int revisionBefore = v2.getRevision();
        LocalDateTime tomorrowNoon = LocalDate.now().plusDays(1).atTime(12, 0);
        ProcessTemplatePublishScheduleRequest request = new ProcessTemplatePublishScheduleRequest();
        request.setScheduledAt(tomorrowNoon);
        request.setRevision(revisionBefore);
        request.setReleaseNote("并发预约说明");
        request.setConfirmedWarnings(List.of());

        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                () -> {
                    ProcessTemplate update = new ProcessTemplate();
                    update.setId(v2.getId());
                    update.setRevision(revisionBefore);
                    update.setName("并发迟到写入");
                    processTemplateService.saveUnpublished(update);
                },
                () -> publishScheduleService.schedule(v2.getId(), request, 1L)));

        boolean saveSucceeded = errors.get(0) == null;
        boolean scheduleSucceeded = errors.get(1) == null;
        assertTrue(saveSucceeded ^ scheduleSucceeded, "保存与预约只允许一个成功: " + errors);
        String name = jdbcTemplate.queryForObject(
                "SELECT name FROM oa_process_template WHERE id = ?", String.class, v2.getId());
        int revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, v2.getId());
        long pending = count("SELECT COUNT(*) FROM oa_process_template_publish_schedule "
                + "WHERE process_template_id = " + v2.getId() + " AND status = 'PENDING'");
        if (scheduleSucceeded) {
            assertEquals("并发预约保存模板", name, "锁定版本不得被并发迟到写入覆盖");
            assertEquals(revisionBefore, revision);
            assertEquals(1L, pending);
        } else {
            assertEquals("并发迟到写入", name);
            assertEquals(revisionBefore + 1, revision);
            assertEquals(0L, pending);
        }
    }

    @Test
    void scheduleRejectedForPublishedVersion() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("已发布不可预约模板", "schedPubKey", "已发布审批");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        LocalDateTime tomorrowNoon = LocalDate.now().plusDays(1).atTime(12, 0);
        scheduleExpecting(v1.getId(), v1.getRevision(), tomorrowNoon, "说明", List.of(),
                201, "已发布的审批模板不能预约发布");
        scheduleExpecting(999999L, 0, tomorrowNoon, "说明", List.of(),
                201, "审批模板不存在");
    }


    @Test
    void dueScheduleSwitchesCurrentVersionPreservesEnabledAndKeepsInFlightOnOldVersion() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("预约到期切换模板", "schedDueKey", "版本一审批");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        ProcessFormVo firstForm = form(v1.getId());
        firstForm.setIdempotencyKey("sched-due-v1-key");
        Approval.StartOutcome first = approval.startUp(alice, firstForm);
        Long firstProcessId = first.processId();
        assertEquals(v1.getId(), processTemplateId(firstProcessId));

        ProcessTemplate v2 = approvalTemplate.createRevision(templateId);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", "schedDueKey.zip", "application/zip",
                singleTaskZip("schedDueKey", "版本二审批")));
        ProcessTemplate update = new ProcessTemplate();
        update.setId(v2.getId());
        update.setRevision(v2.getRevision());
        update.setProcessDefinitionKey(uploaded.processDefinitionKey());
        update.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(update);
        // 停用模板后预约发布：发布与启停独立，到期切换不改变启停。
        processTemplateService.setEnabled(templateId, false);

        LocalDateTime scheduledAt = LocalDate.now().plusDays(1).atTime(12, 0);
        int v2Revision = approvalTemplate.read(v2.getId()).getRevision();
        String scheduled = scheduleExpecting(v2.getId(), v2Revision, scheduledAt,
                "到期切换制度", List.of(), 200, null);
        long scheduleId = objectMapper.readTree(scheduled).path("data").path("id").asLong();

        assertEquals(1, scheduleRunner.executeDue(scheduledAt.plusMinutes(1)));
        assertEquals(v2.getId(), currentVersionId(templateId));
        assertEquals(ApprovalTemplateSupport.已发布,
                approvalTemplate.read(v2.getId()).getStatus());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT enabled FROM oa_process_template_def WHERE id = ?", Integer.class, templateId));
        processTemplateService.setEnabled(templateId, true);
        Map<String, Object> scheduleRow = jdbcTemplate.queryForMap(
                "SELECT status, executed_at, failure_reason FROM oa_process_template_publish_schedule "
                        + "WHERE id = ?", scheduleId);
        assertEquals("EXECUTED", scheduleRow.get("status"));
        assertNotNull(scheduleRow.get("executed_at"));
        assertNull(scheduleRow.get("failure_reason"));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_template_publication "
                + "WHERE process_template_id = " + v2.getId()));

        // 在途审批继续沿用原版本与旧流程任务名，并可在切换后正常通过。
        Task inflightTask = taskService.createTaskQuery()
                .processInstanceId(first.processInstanceId()).singleResult();
        assertEquals("版本一审批", inflightTask.getName());
        assertEquals(v1.getId(), processTemplateId(firstProcessId));
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(firstProcessId);
        decision.setTaskId(inflightTask.getId());
        decision.setStatus(1);
        approval.approve(zhangsan, decision);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, firstProcessId));

        // 同一次提交重试（同幂等键、携带旧版本 id）仍返回原审批，不因切版重复发起。
        ProcessFormVo replay = form(v1.getId());
        replay.setIdempotencyKey("sched-due-v1-key");
        assertEquals(firstProcessId, approval.startUp(alice, replay).processId());
        // 旧版本新申请被拒并提示核对新版（旧表单核对规则保留）。
        ProcessFormVo oldVersionStart = form(v1.getId());
        oldVersionStart.setIdempotencyKey("sched-due-old-new");
        BusinessException rejectedOld = assertThrows(BusinessException.class,
                () -> approval.startUp(alice, oldVersionStart));
        assertEquals("审批模板已更新，请核对新版后重新提交", rejectedOld.getMessage());

        // 新申请使用新切换的版本。
        ProcessFormVo newForm = form(v2.getId());
        newForm.setIdempotencyKey("sched-due-v2-key");
        Approval.StartOutcome second = approval.startUp(alice, newForm);
        assertEquals(v2.getId(), processTemplateId(second.processId()));
        ProcessInstance secondInstance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(second.processInstanceId()).singleResult();
        assertEquals("版本二审批", taskService.createTaskQuery()
                .processInstanceId(secondInstance.getId()).singleResult().getName());

        // 复制历史为新版本的规则保留：从 V1 恢复生成递增的未发布 V3 并记录恢复来源。
        ProcessTemplate restored = approvalTemplate.restoreVersion(templateId, v1.getId());
        assertEquals(3, restored.getVersionNo());
        assertEquals(v1.getId(), restored.getRestoredFromVersionId());
    }

    @Test
    void concurrentDueExecutionSwitchesExactlyOnce() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("双实例预约模板", "schedRaceKey", "版本一审批");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        ProcessTemplate v2 = approvalTemplate.createRevision(templateId);
        LocalDateTime scheduledAt = LocalDate.now().plusDays(1).atTime(12, 0);
        scheduleExpecting(v2.getId(), v2.getRevision(), scheduledAt, "双实例预约", List.of(),
                200, null);
        LocalDateTime due = scheduledAt.plusMinutes(1);

        AtomicInteger processed = new AtomicInteger();
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(2,
                () -> processed.addAndGet(scheduleRunner.executeDue(due)));
        assertTrue(errors.stream().allMatch(java.util.Objects::isNull), "并发执行不应抛错: " + errors);
        assertEquals(1, processed.get(), "双实例扫描同一到期预约只允许一个实例执行");
        assertEquals(v2.getId(), currentVersionId(templateId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_template_publication "
                + "WHERE process_template_id = " + v2.getId()));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_template_publish_schedule "
                + "WHERE process_template_id = " + v2.getId() + " AND status = 'EXECUTED'"));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_template_publish_schedule "
                + "WHERE process_template_id = " + v2.getId() + " AND status = 'FAILED'"));
    }

    @Test
    void cancelledScheduleDoesNotExecuteAtDueTime() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("取消不执行模板", "schedCancelKey", "版本一审批");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        ProcessTemplate v2 = approvalTemplate.createRevision(templateId);
        LocalDateTime scheduledAt = LocalDate.now().plusDays(1).atTime(12, 0);
        scheduleExpecting(v2.getId(), v2.getRevision(), scheduledAt, "取消预约", List.of(),
                200, null);
        mockMvc.perform(post("/admin/process/processTemplate/schedule/" + v2.getId() + "/cancel")
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));

        assertEquals(0, scheduleRunner.executeDue(scheduledAt.plusMinutes(1)));
        assertEquals(v1.getId(), currentVersionId(templateId));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_template_publication "
                + "WHERE process_template_id = " + v2.getId()));
        assertEquals("CANCELLED", jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template_publish_schedule "
                        + "WHERE process_template_id = ?", String.class, v2.getId()));
    }

    @Test
    void failedDueRevalidationKeepsOriginalVersionRecordsReasonRemindsAndAllowsReschedule()
            throws Exception {
        ProcessTemplate v1 = saveVisualTemplate("失败保留原版模板",
                """
                [{"type":"inputNumber","field":"amount","title":"金额"}]
                """,
                """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":5}}
                ]}
                """);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        ProcessTemplate v2 = approvalTemplate.createRevision(templateId);
        // 让 v2 使用指定人员 5 的可视化设计（默认复制 v1 设计，先模拟成功取得发布依据）。
        assertTrue(simulate(v2.getId(), 4L, Map.of("amount", "100")).path("success").asBoolean());
        List<String> warnings = PublishTestSupport.checkWarningCodes(
                mockMvc, objectMapper, adminToken(), v2.getId());
        LocalDateTime scheduledAt = LocalDate.now().plusDays(1).atTime(12, 0);
        String scheduled = scheduleExpecting(v2.getId(), v2.getRevision(), scheduledAt,
                "失败保留原版", warnings, 200, null);
        long scheduleId = objectMapper.readTree(scheduled).path("data").path("id").asLong();

        // 到期前指定人员被停用：到期复验阻断，保留原生效版本并记录原因。
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 5");
        assertEquals(0, scheduleRunner.executeDue(scheduledAt.plusMinutes(1)));
        assertEquals(v1.getId(), currentVersionId(templateId));
        assertEquals(ApprovalTemplateSupport.未发布,
                approvalTemplate.read(v2.getId()).getStatus());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_template_publication "
                + "WHERE process_template_id = " + v2.getId()));
        Map<String, Object> failed = jdbcTemplate.queryForMap(
                "SELECT status, failure_reason, executed_at FROM oa_process_template_publish_schedule "
                        + "WHERE id = ?", scheduleId);
        assertEquals("FAILED", failed.get("status"));
        assertNotNull(failed.get("executed_at"));
        String failureReason = String.valueOf(failed.get("failure_reason"));
        assertTrue(failureReason.contains("指定人员不存在或已停用"), failureReason);

        // 后台提醒：模板详情与版本行带失败状态与原因；模板列表行也可见。
        mockMvc.perform(get("/admin/process/processTemplate/template/" + templateId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.publishSchedule.status").value("FAILED"))
                .andExpect(jsonPath("$.data.publishSchedule.failureReason").value(failureReason));
        String list = mockMvc.perform(get("/admin/process/processTemplate/1/10")
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(list.contains("\"status\":\"FAILED\""), list);
        assertTrue(list.contains(failureReason), list);

        // 失败后未发布版本解除锁定，可编辑修复；重新安排后到期复验通过才切换。
        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = 5");
        updateExpecting(v2.getId(), v2.getRevision(), "修复后重新安排", 200, null);
        String rescheduled = scheduleExpecting(v2.getId(), v2.getRevision() + 1, scheduledAt,
                "重新安排", warnings, 200, null);
        long rescheduleId = objectMapper.readTree(rescheduled).path("data").path("id").asLong();
        assertEquals(1, scheduleRunner.executeDue(scheduledAt.plusMinutes(1)));
        assertEquals(v2.getId(), currentVersionId(templateId));
        assertEquals("EXECUTED", jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template_publish_schedule WHERE id = ?",
                String.class, rescheduleId));
    }

    @Test
    void visualScheduleRequiresSimulationAndConfirmationsAndCancelEditInvalidatesEvidence()
            throws Exception {
        ProcessTemplate v1 = saveVisualTemplate("预约可视化模板",
                """
                [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
                  "props":{"precision":2}}]
                """,
                """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                                "approver":{"sourceType":"USER","targetId":5}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        ProcessTemplate v2 = approvalTemplate.createRevision(templateId);
        LocalDateTime scheduledAt = LocalDate.now().plusDays(1).atTime(12, 0);

        // 尚未模拟：与立即发布同一门槛。
        scheduleExpecting(v2.getId(), v2.getRevision(), scheduledAt, "未模拟", List.of(),
                201, "成功模拟");
        assertTrue(simulate(v2.getId(), 4L, Map.of("amount", "5000.01")).path("success").asBoolean());
        List<String> warnings = PublishTestSupport.checkWarningCodes(
                mockMvc, objectMapper, adminToken(), v2.getId());
        assertFalse(warnings.isEmpty());
        scheduleExpecting(v2.getId(), v2.getRevision(), scheduledAt, "未确认警告", List.of(),
                201, "未确认的风险警告");
        scheduleExpecting(v2.getId(), v2.getRevision(), scheduledAt, "确认警告", warnings,
                200, null);

        // 取消后编辑（改阈值）使旧模拟失效：再次预约必须重新模拟并重新确认。
        mockMvc.perform(post("/admin/process/processTemplate/schedule/" + v2.getId() + "/cancel")
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        String updatedDesign = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5001 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5001"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                                "approver":{"sourceType":"USER","targetId":5}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", v2.getId());
        body.put("revision", v2.getRevision());
        body.put("name", "预约可视化模板");
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", updatedDesign);
        body.put("formProps",
                "[{\"type\":\"inputNumber\",\"field\":\"amount\",\"title\":\"报销金额\",\"$required\":true,\"props\":{\"precision\":2}}]");
        body.put("formOptions", "{}");
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        scheduleExpecting(v2.getId(), v2.getRevision() + 1, scheduledAt, "改后未模拟", warnings,
                201, "成功模拟");
        assertTrue(simulate(v2.getId(), 4L, Map.of("amount", "5000.01")).path("success").asBoolean());
        List<String> newWarnings = PublishTestSupport.checkWarningCodes(
                mockMvc, objectMapper, adminToken(), v2.getId());
        scheduleExpecting(v2.getId(), v2.getRevision() + 1, scheduledAt, "重新确认", newWarnings,
                200, null);
    }

    // ---------------------------------------------------------------- helpers

    private String scheduleExpecting(long versionId, int revision, LocalDateTime scheduledAt,
                                     String releaseNote, List<String> warnings,
                                     int expectedCode, String expectedMessage) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("scheduledAt", scheduledAt.toString());
        body.put("revision", revision);
        body.put("releaseNote", releaseNote);
        if (!warnings.isEmpty()) {
            body.put("confirmedWarnings", warnings);
        }
        var result = mockMvc.perform(post("/admin/process/processTemplate/schedule/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(expectedCode));
        if (expectedMessage != null) {
            result.andExpect(jsonPath("$.message", org.hamcrest.Matchers.containsString(expectedMessage)));
        }
        return result.andReturn().getResponse().getContentAsString();
    }

    private void publishExpecting(long versionId, int revision, int expectedCode,
                                  String expectedMessage) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("revision", revision);
        body.put("releaseNote", "立即发布");
        var result = mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(expectedCode));
        if (expectedMessage != null) {
            result.andExpect(jsonPath("$.message").value(expectedMessage));
        }
    }

    private void updateExpecting(long versionId, int revision, String name,
                                 int expectedCode, String expectedMessage) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", versionId);
        body.put("revision", revision);
        body.put("name", name);
        body.put("processTypeId", 1);
        var result = mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(expectedCode));
        if (expectedMessage != null) {
            result.andExpect(jsonPath("$.message").value(expectedMessage));
        }
    }

    private ProcessTemplate saveUploadedTemplate(String name, String key, String taskName)
            throws IOException {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setIconUrl("icons/upload.png");
        template.setProcessTypeId(1L);
        template.setDescription("预约发布测试模板");
        template.setFormProps("[]");
        template.setFormOptions("{}");
        template.setProcessSource(ApprovalTemplateSupport.来源_上传);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", key + ".zip", "application/zip", singleTaskZip(key, taskName)));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private Long currentVersionId(Long templateId) {
        return jdbcTemplate.queryForObject(
                "SELECT current_version_id FROM oa_process_template_def WHERE id = ?",
                Long.class, templateId);
    }

    private long count(String sql) {
        Long result = jdbcTemplate.queryForObject(sql, Long.class);
        return result == null ? 0L : result;
    }

    private String adminToken() {
        Long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(adminId, "admin");
    }

    private ProcessTemplate saveVisualTemplate(String name, String formProps, String design) {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setIconUrl("icons/visual.png");
        template.setProcessTypeId(1L);
        template.setDescription("预约发布可视化测试模板");
        template.setFormProps(formProps);
        template.setFormOptions("{}");
        template.setProcessSource(ApprovalTemplateSupport.来源_可视化);
        template.setDesignDefinition(design);
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private JsonNode simulate(long versionId, long applicantId, Map<String, Object> testData)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", applicantId);
        body.put("testData", testData);
        String response = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("data");
    }

    private Long processTemplateId(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE id = ?", Long.class, processId);
    }

    private static ProcessFormVo form(Long templateId) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{},\"formShowData\":{}}");
        return form;
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }

    private static byte[] singleTaskZip(String processDefinitionKey, String taskName) throws IOException {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="approval" name="%s" activiti:assignee="zhangsan"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="flow1" sourceRef="start" targetRef="approval"/>
                    <sequenceFlow id="flow2" sourceRef="approval" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(processDefinitionKey, taskName);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("approval.bpmn20.xml"));
            zip.write(bpmn.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}
