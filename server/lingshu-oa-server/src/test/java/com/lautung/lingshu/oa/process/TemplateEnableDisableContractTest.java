package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批设计器 03/20（#568，ADR 0093）：模板启用、停用与发起资格。
 *
 * <p>覆盖：启停不改变已发布内容、当前版本选择与未发布版本；停用后通用列表、旧链接、
 * 直接提交与业务发起均拒绝新发起，历史可查、在途待办仍可处理；重新启用核验发布证据与
 * 发起资格；发布新内容不会自动解除停用（A07）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class TemplateEnableDisableContractTest {

    private static final int 审批通过 = 2;

    @Autowired
    private ApprovalTemplate approvalTemplate;

    @Autowired
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private Approval approval;

    @Autowired
    private ApprovalListReader approvalListReader;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private TaskService taskService;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }

    @AfterEach
    void clearEnableDisableState() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        jdbcTemplate.update("DELETE FROM oa_business_template");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id >= 100");
    }

    @Test
    void disableKeepsPublishedContentCurrentVersionAndAllowsEditingUnpublishedDraft() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("停用内容模板", "disableContent", "内容审批",
                "disableContent.zip");
        approvalTemplate.publish(v1.getId(), approvalTemplate.read(v1.getId()).getRevision());
        Long templateId = v1.getTemplateId();

        ProcessTemplate before = approvalTemplate.read(v1.getId());
        Map<String, Object> publicationBefore = publicationRow(v1.getId());
        Long currentBefore = currentVersionId(templateId);

        ProcessTemplateDetailVo disabled = processTemplateService.setEnabled(templateId, false);

        assertFalse(Boolean.TRUE.equals(disabled.getEnabled()));
        assertEquals(currentBefore, disabled.getCurrentVersionId());
        assertEquals(1, disabled.getVersions().size());
        assertEquals(ApprovalTemplateSupport.已发布, disabled.getVersions().get(0).getStatus());
        assertNull(disabled.getUnpublishedVersionId());
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));

        // 已发布内容与当前版本选择保持不变，发布证据原样保留。
        ProcessTemplate after = approvalTemplate.read(v1.getId());
        assertEquals(before.getName(), after.getName());
        assertEquals(before.getDescription(), after.getDescription());
        assertEquals(before.getFormProps(), after.getFormProps());
        assertEquals(before.getFormOptions(), after.getFormOptions());
        assertEquals(before.getProcessDefinitionKey(), after.getProcessDefinitionKey());
        assertEquals(before.getProcessDefinitionPath(), after.getProcessDefinitionPath());
        assertEquals(before.getStatus(), after.getStatus());
        assertEquals(ApprovalTemplateSupport.已发布, after.getStatus());
        assertFalse(Boolean.TRUE.equals(after.getTemplateEnabled()));
        assertEquals(currentVersionId(templateId), currentBefore);
        assertEquals(publicationBefore, publicationRow(v1.getId()));

        // 停用后仍可创建并编辑未发布版本；同一模板仍只允许一个未发布版本。
        ProcessTemplate revision = processTemplateService.createRevision(templateId);
        assertEquals(ApprovalTemplateSupport.未发布, revision.getStatus());
        assertEquals(currentBefore, currentVersionId(templateId));
        ProcessTemplate edit = new ProcessTemplate();
        edit.setId(revision.getId());
        edit.setRevision(revision.getRevision());
        edit.setName("停用期间改草稿");
        approvalTemplate.saveUnpublished(edit);
        assertEquals("停用期间改草稿", approvalTemplate.read(revision.getId()).getName());
        assertEquals(currentBefore, currentVersionId(templateId));
        BusinessException second = assertThrows(BusinessException.class,
                () -> processTemplateService.createRevision(templateId));
        assertEquals(201, second.getCode());
        assertTrue(second.getMessage().contains("已有未发布版本"));

        approvalTemplate.removeUnpublished(revision.getId());
        assertNull(approvalTemplate.readTemplate(templateId).getUnpublishedVersionId());
        assertEquals(currentBefore, currentVersionId(templateId));
    }

    @Test
    void disabledTemplateBlocksListOldLinkDirectSubmitAndBusinessStartWhileHistoryStaysReadable()
            throws Exception {
        ProcessTemplate template = saveUploadedTemplate("停用发起模板", "disableStart", "停用审批",
                "disableStart.zip");
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        Long templateId = template.getTemplateId();
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");

        Approval.StartOutcome started = approval.startUp(alice, form(template.getId()));
        Long processId = started.processId();
        ProcessVo pendingBefore = approvalListReader.pending(new Page<>(1, 10), zhangsan)
                .getRecords().stream()
                .filter(row -> processId.equals(row.getId()))
                .findFirst()
                .orElseThrow();

        processTemplateService.setEnabled(templateId, false);

        ProcessTemplateDetailVo detail = approvalTemplate.readTemplate(templateId);
        assertFalse(Boolean.TRUE.equals(detail.getEnabled()));
        ProcessTemplate listed = approvalTemplate.findPage(new Page<>(1, 50)).getRecords().stream()
                .filter(row -> template.getId().equals(row.getId()))
                .findFirst()
                .orElseThrow();
        assertFalse(Boolean.TRUE.equals(listed.getTemplateEnabled()));
        assertFalse(Boolean.TRUE.equals(listed.getAvailableForInitiation()));
        assertEquals("审批模板已停用，暂不可发起", listed.getAvailabilityMessage());
        ProcessTemplate read = approvalTemplate.read(template.getId());
        assertFalse(Boolean.TRUE.equals(read.getAvailableForInitiation()));
        assertEquals("审批模板已停用，暂不可发起", read.getAvailabilityMessage());
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .noneMatch(candidate -> template.getId().equals(candidate.getId())));
        BusinessException resolved = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForInitiation(template.getId()));
        assertEquals(201, resolved.getCode());
        assertEquals("审批模板已停用，暂不可发起", resolved.getMessage());

        String aliceToken = authTokens.token(2L, "alice");
        mockMvc.perform(get("/admin/process/getProcessTemplate/" + template.getId())
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.availableForInitiation").value(false))
                .andExpect(jsonPath("$.data.availabilityMessage").value("审批模板已停用，暂不可发起"));
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processTemplateId\":" + template.getId() + ",\"processTypeId\":1,"
                                + "\"formValues\":\"{\\\"formData\\\":{},\\\"formShowData\\\":{}}\","
                                + "\"idempotencyKey\":\"disabled-direct-start\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批模板已停用，暂不可发起"));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process"));
        BusinessException direct = assertThrows(BusinessException.class,
                () -> approval.startUp(alice, form(template.getId())));
        assertEquals(201, direct.getCode());
        assertEquals("审批模板已停用，暂不可发起", direct.getMessage());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process"));

        // 在途待办仍可处理，历史仍可查。
        assertNotNull(pendingBefore.getTaskId());
        Task inflight = taskService.createTaskQuery()
                .processInstanceId(started.processInstanceId())
                .singleResult();
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(processId);
        decision.setTaskId(inflight.getId());
        decision.setStatus(1);
        approval.approve(zhangsan, decision);
        assertEquals(审批通过, processStatus(processId));
        assertEquals(template.getId(), processTemplateId(processId));
        assertTrue(approvalListReader.started(new Page<>(1, 10), alice).getRecords().stream()
                .anyMatch(row -> processId.equals(row.getId()) && row.getStatus() == 审批通过));
        Map<String, Object> shown = approval.show(alice, processId);
        assertNotNull(shown);
        assertNotNull(shown.get("process"));

        // 业务模板停用后业务发起同样拒绝。
        ProcessTemplate business = saveUploadedBusinessTemplate(
                "业务停用模板", "expense.claim", "disableBusiness", "disableBusiness.zip");
        approvalTemplate.publish(business.getId(), approvalTemplate.read(business.getId()).getRevision());
        assertEquals(business.getId(), approvalTemplate.resolveForBusinessInitiation(
                "expense.claim", business.getTemplateId()).template().getId());
        processTemplateService.setEnabled(business.getTemplateId(), false);
        BusinessException businessRejected = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForBusinessInitiation(
                        "expense.claim", business.getTemplateId()));
        assertEquals(201, businessRejected.getCode());
        assertEquals("审批模板已停用，暂不可发起", businessRejected.getMessage());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process WHERE process_template_id = "
                + business.getId()));
    }

    @Test
    void enableRequiresPublicationEvidenceAndValidInitiationQualification() throws Exception {
        ProcessTemplate template = saveUploadedTemplate("启用核验模板", "enableEvidence", "启用审批",
                "enableEvidence.zip");
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        Long templateId = template.getTemplateId();
        SysUser alice = user(2L, "alice", "小艾");

        processTemplateService.setEnabled(templateId, false);
        ProcessTemplateDetailVo enabled = processTemplateService.setEnabled(templateId, true);
        assertTrue(Boolean.TRUE.equals(enabled.getEnabled()));
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .anyMatch(candidate -> template.getId().equals(candidate.getId())));
        assertEquals(template.getId(),
                approvalTemplate.resolveForInitiation(template.getId()).template().getId());

        // 发布证据损坏：重新启用失败且保持停用。
        processTemplateService.setEnabled(templateId, false);
        String originalSha = jdbcTemplate.queryForObject(
                "SELECT artifact_sha256 FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, template.getId());
        jdbcTemplate.update("UPDATE oa_process_template_publication SET artifact_sha256 = ? "
                + "WHERE process_template_id = ?", "0".repeat(64), template.getId());
        BusinessException brokenEvidence = assertThrows(BusinessException.class,
                () -> processTemplateService.setEnabled(templateId, true));
        assertEquals(201, brokenEvidence.getCode());
        assertEquals("暂不可发起，需核实原审批内容", brokenEvidence.getMessage());
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .noneMatch(candidate -> template.getId().equals(candidate.getId())));
        jdbcTemplate.update("UPDATE oa_process_template_publication SET artifact_sha256 = ? "
                + "WHERE process_template_id = ?", originalSha, template.getId());

        // 用途待核实：重新启用失败且保持停用。
        jdbcTemplate.update("UPDATE oa_process_template_def SET purpose = 'UNKNOWN' WHERE id = ?",
                templateId);
        BusinessException unknownPurpose = assertThrows(BusinessException.class,
                () -> processTemplateService.setEnabled(templateId, true));
        assertEquals(201, unknownPurpose.getCode());
        assertEquals("暂不可发起，需核实模板用途或关系", unknownPurpose.getMessage());
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));
        jdbcTemplate.update("UPDATE oa_process_template_def SET purpose = 'GENERAL' WHERE id = ?",
                templateId);

        // 通用模板被业务映射（绑定不能绕过用途）：重新启用失败。
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id, is_deleted) "
                + "VALUES ('expense.claim', ?, 0)", templateId);
        BusinessException bound = assertThrows(BusinessException.class,
                () -> processTemplateService.setEnabled(templateId, true));
        assertEquals(201, bound.getCode());
        assertEquals("业务单据请从业务页发起", bound.getMessage());
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE process_template_id = ?", templateId);

        // 恢复后重新启用成功并可发起。
        ProcessTemplateDetailVo reenabled = processTemplateService.setEnabled(templateId, true);
        assertTrue(Boolean.TRUE.equals(reenabled.getEnabled()));
        approval.startUp(alice, form(template.getId()));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process WHERE process_template_id = "
                + template.getId()));
    }

    @Test
    void enablingNeverPublishedTemplateIsRejected() {
        ProcessTemplate draft = saveUploadedDraft("未发布启用模板", "enableDraft", "草稿审批");
        Long templateId = draft.getTemplateId();
        processTemplateService.setEnabled(templateId, false);
        BusinessException rejected = assertThrows(BusinessException.class,
                () -> processTemplateService.setEnabled(templateId, true));
        assertEquals(201, rejected.getCode());
        assertTrue(rejected.getMessage().contains("发布"));
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));
    }

    @Test
    void publishingNewVersionWhileDisabledKeepsTemplateDisabledUntilReenabled() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("停用发布模板", "enablePublish", "版本一审批",
                "enablePublish.zip");
        approvalTemplate.publish(v1.getId(), approvalTemplate.read(v1.getId()).getRevision());
        Long templateId = v1.getTemplateId();
        processTemplateService.setEnabled(templateId, false);

        ProcessTemplate revision = processTemplateService.createRevision(templateId);
        assertEquals(ApprovalTemplateSupport.未发布, revision.getStatus());
        approvalTemplate.publish(revision.getId(), approvalTemplate.read(revision.getId()).getRevision());

        // 发布新内容切换当前版本，但绝不自动解除停用（A07）。
        assertEquals(revision.getId(), currentVersionId(templateId));
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));
        ProcessTemplateDetailVo afterPublish = approvalTemplate.readTemplate(templateId);
        assertFalse(Boolean.TRUE.equals(afterPublish.getEnabled()));
        assertEquals(revision.getId(), afterPublish.getCurrentVersionId());
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .noneMatch(candidate -> revision.getId().equals(candidate.getId())));
        BusinessException disabledStart = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForInitiation(revision.getId()));
        assertEquals("审批模板已停用，暂不可发起", disabledStart.getMessage());
        assertEquals(ApprovalTemplateSupport.已发布, approvalTemplate.read(v1.getId()).getStatus());

        // 重新启用核验新当前版本的证据后恢复发起，旧版本链接明确拒绝。
        ProcessTemplateDetailVo enabled = processTemplateService.setEnabled(templateId, true);
        assertTrue(Boolean.TRUE.equals(enabled.getEnabled()));
        assertEquals(revision.getId(),
                approvalTemplate.resolveForInitiation(revision.getId()).template().getId());
        BusinessException oldLink = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForInitiation(v1.getId()));
        assertEquals("审批模板已更新，请核对新版后重新提交", oldLink.getMessage());
    }

    @Test
    void endpointTogglesTemplateEnabledAndReportsEvidenceFailure() throws Exception {
        ProcessTemplate template = saveUploadedTemplate("接口启停模板", "enableApi", "接口启停审批",
                "enableApi.zip");
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        Long templateId = template.getTemplateId();
        Long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        String token = authTokens.token(adminId, "admin");

        mockMvc.perform(put("/admin/process/processTemplate/enabled/" + templateId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.currentVersionId").value(template.getId()));
        assertFalse(Boolean.TRUE.equals(approvalTemplate.readTemplate(templateId).getEnabled()));

        mockMvc.perform(put("/admin/process/processTemplate/enabled/" + templateId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.enabled").value(true));

        mockMvc.perform(put("/admin/process/processTemplate/enabled/" + templateId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
        jdbcTemplate.update("UPDATE oa_process_template_publication SET artifact_sha256 = ? "
                + "WHERE process_template_id = ?", "0".repeat(64), template.getId());
        mockMvc.perform(put("/admin/process/processTemplate/enabled/" + templateId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("暂不可发起，需核实原审批内容"));
        assertFalse(Boolean.TRUE.equals(approvalTemplate.readTemplate(templateId).getEnabled()));
    }

    @Test
    void disableSavePurposeAndPublishWritesKeepOtherTemplateColumns() throws Exception {
        ProcessTemplate business = saveUploadedBusinessTemplate(
                "停用业务模板", "expense.claim", "disableBusiness", "disableBusiness.zip");
        Long templateId = business.getTemplateId();
        processTemplateService.setEnabled(templateId, false);
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));
        assertEquals("expense.claim", jdbcTemplate.queryForObject(
                "SELECT business_type FROM oa_process_template_def WHERE id = ?", String.class, templateId));

        // 停用后保存草稿只写元数据列：enabled 与 business_type 保持。
        ProcessTemplate draft = new ProcessTemplate();
        draft.setId(business.getId());
        draft.setRevision(business.getRevision());
        draft.setName("停用后改名");
        approvalTemplate.saveUnpublished(draft);
        assertEquals("停用后改名", approvalTemplate.readTemplate(templateId).getName());
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));
        assertEquals("expense.claim", jdbcTemplate.queryForObject(
                "SELECT business_type FROM oa_process_template_def WHERE id = ?", String.class, templateId));

        // 未发布可改用途：只写用途/业务类型列，不把 enabled 改回启用。
        ProcessTemplateDetailVo general = processTemplateService.updatePurpose(templateId, "GENERAL", null);
        assertEquals("GENERAL", general.getPurpose());
        assertNull(general.getBusinessType());
        assertFalse(Boolean.TRUE.equals(general.getEnabled()));
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));

        processTemplateService.updatePurpose(templateId, "BUSINESS", "expense.claim");
        approvalTemplate.publish(business.getId(), approvalTemplate.read(business.getId()).getRevision());
        assertEquals(business.getId(), currentVersionId(templateId));
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));
        assertEquals("expense.claim", jdbcTemplate.queryForObject(
                "SELECT business_type FROM oa_process_template_def WHERE id = ?", String.class, templateId));

        // 停用期间创建修订并保存：current_version_id 不被旧快照覆盖回旧值。
        ProcessTemplate revision = processTemplateService.createRevision(templateId);
        ProcessTemplate edit = new ProcessTemplate();
        edit.setId(revision.getId());
        edit.setRevision(revision.getRevision());
        edit.setName("停用新版本改名");
        approvalTemplate.saveUnpublished(edit);
        assertEquals(business.getId(), currentVersionId(templateId));
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));
        assertEquals("expense.claim", jdbcTemplate.queryForObject(
                "SELECT business_type FROM oa_process_template_def WHERE id = ?", String.class, templateId));
    }

    @Test
    void saveUnpublishedLocksTemplateDefRowBeforeReadingPurpose() throws Exception {
        ProcessTemplate business = saveUploadedBusinessTemplate(
                "保存锁模板层模板", "expense.claim", "lockDefSave", "lockDefSave.zip");
        Long templateId = business.getTemplateId();
        ProcessTemplate update = new ProcessTemplate();
        update.setId(business.getId());
        update.setRevision(business.getRevision());
        update.setName("锁模板层后改名");

        ConcurrencyContractSupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "oa_process_template_def", templateId,
                "保存草稿", () -> {
                    approvalTemplate.saveUnpublished(update);
                    return null;
                });

        assertEquals("锁模板层后改名", jdbcTemplate.queryForObject(
                "SELECT name FROM oa_process_template WHERE id = ?", String.class, business.getId()));
        assertEquals("expense.claim", jdbcTemplate.queryForObject(
                "SELECT business_type FROM oa_process_template_def WHERE id = ?", String.class, templateId));
        assertEquals("BUSINESS", jdbcTemplate.queryForObject(
                "SELECT purpose FROM oa_process_template_def WHERE id = ?", String.class, templateId));
    }

    @Test
    void concurrentDisableAndDraftSaveKeepDisabledAndBusinessType() throws Exception {
        ProcessTemplate business = saveUploadedBusinessTemplate(
                "并发停用业务模板", "expense.claim", "concurrentDisable", "concurrentDisable.zip");
        Long templateId = business.getTemplateId();
        Long versionId = business.getId();
        int revision = business.getRevision();
        java.util.List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(java.util.List.of(
                () -> processTemplateService.setEnabled(templateId, false),
                () -> {
                    ProcessTemplate update = new ProcessTemplate();
                    update.setId(versionId);
                    update.setRevision(revision);
                    update.setName("并发保存改名");
                    approvalTemplate.saveUnpublished(update);
                }));
        assertTrue(errors.stream().allMatch(error -> error == null), errors.toString());
        assertEquals(0, count("SELECT enabled FROM oa_process_template_def WHERE id = " + templateId));
        assertEquals("expense.claim", jdbcTemplate.queryForObject(
                "SELECT business_type FROM oa_process_template_def WHERE id = ?", String.class, templateId));
    }

    // ---------------------------------------------------------------- fixtures

    private ProcessTemplate saveUploadedTemplate(
            String name, String key, String taskName, String fileName) throws IOException {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setIconUrl("icons/upload.png");
        template.setProcessTypeId(1L);
        template.setDescription("启停测试模板说明");
        template.setFormProps("[{\"field\":\"days\"}]");
        template.setFormOptions("{\"form\":{}}");
        template.setProcessSource(ApprovalTemplateSupport.来源_上传);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", fileName, "application/zip", singleTaskZip(key, taskName)));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private ProcessTemplate saveUploadedDraft(String name, String key, String taskName) {
        try {
            ProcessTemplate template = new ProcessTemplate();
            template.setName(name);
            template.setProcessTypeId(1L);
            template.setProcessSource(ApprovalTemplateSupport.来源_上传);
            var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                    "file", key + ".zip", "application/zip", singleTaskZip(key, taskName)));
            template.setProcessDefinitionKey(uploaded.processDefinitionKey());
            template.setProcessDefinitionPath(uploaded.processDefinitionPath());
            approvalTemplate.saveUnpublished(template);
            return template;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private ProcessTemplate saveUploadedBusinessTemplate(
            String name, String businessType, String key, String fileName) throws IOException {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setProcessTypeId(1L);
        template.setTemplatePurpose(ApprovalTemplateSupport.用途_业务);
        template.setTemplateBusinessType(businessType);
        template.setProcessSource(ApprovalTemplateSupport.来源_上传);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", fileName, "application/zip", singleTaskZip(key, "业务审批")));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private Map<String, Object> publicationRow(Long templateId) {
        return jdbcTemplate.queryForMap(
                "SELECT artifact_path, artifact_sha256, process_definition_key, deployment_id, "
                        + "process_definition_id FROM oa_process_template_publication "
                        + "WHERE process_template_id = ?", templateId);
    }

    private Long currentVersionId(Long templateId) {
        return jdbcTemplate.queryForObject(
                "SELECT current_version_id FROM oa_process_template_def WHERE id = ?",
                Long.class, templateId);
    }

    private Long processTemplateId(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE id = ?", Long.class, processId);
    }

    private int processStatus(Long processId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        return status == null ? -99 : status;
    }

    private long count(String sql) {
        Long result = jdbcTemplate.queryForObject(sql, Long.class);
        return result == null ? 0L : result;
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
