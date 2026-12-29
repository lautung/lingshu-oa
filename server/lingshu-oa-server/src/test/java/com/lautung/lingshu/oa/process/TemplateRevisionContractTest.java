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
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批设计器 04/20（#569，ADR 0093）：创建新版本（修订）与发布切换。
 *
 * <p>覆盖：修订复制表单/流程/审批人规则且抄送独立、并发创建只产生一份未发布版本、
 * 发布成功立即切换当前生效版本、发布失败保留原生效版本与未发布内容、已发布版本只读
 * 不可删/改回未发布，以及 A06 的在途/历史沿用原版、新申请与拒绝或撤回重提使用新版、
 * 同键重试幂等。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class TemplateRevisionContractTest {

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

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }

    @AfterEach
    void clearRevisionState() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        jdbcTemplate.update("DELETE FROM oa_process_cc_rule WHERE process_definition_key LIKE 'visual_%' "
                + "OR process_definition_key LIKE 'rev%'");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id >= 100");
    }

    @Test
    void revisionCopiesVisualFormProcessDefinitionsAndKeepsCcRulesIndependent() throws Exception {
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"},"position":{"x":120,"y":0}}
                ]}
                """;
        String formProps = "[{\"field\":\"reason\",\"title\":\"报销事由\"}]";
        String formOptions = "{\"form\":{\"labelWidth\":\"120px\"}}";
        ProcessTemplate v1 = saveVisualTemplate("修订可视化模板", formProps, formOptions, design);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        String oldKey = jdbcTemplate.queryForObject(
                "SELECT process_definition_key FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, v1.getId());
        assertEquals("visual_" + v1.getId() + "_v1", oldKey);
        insertCcRule(oldKey, "node_1", 5L);

        ProcessTemplate revision = processTemplateService.createRevision(templateId);

        assertNotNull(revision.getId());
        assertFalse(v1.getId().equals(revision.getId()));
        assertEquals(templateId, revision.getTemplateId());
        assertEquals(2, revision.getVersionNo());
        assertEquals(ApprovalTemplateSupport.未发布, revision.getStatus());
        ProcessTemplate saved = approvalTemplate.read(revision.getId());
        assertEquals("修订可视化模板", saved.getName());
        assertEquals("icons/visual.png", saved.getIconUrl());
        assertEquals(1L, saved.getProcessTypeId());
        assertEquals("可视化修订模板说明", saved.getDescription());
        assertEquals(formProps, saved.getFormProps());
        assertEquals(formOptions, saved.getFormOptions());
        assertEquals(design, saved.getDesignDefinition());
        assertEquals(ApprovalTemplateSupport.来源_可视化, saved.getProcessSource());
        assertFalse(Boolean.TRUE.equals(saved.getAvailableForInitiation()));

        // 原生效版本与未发布修订并存：[v1, v2]；编辑期间仍只有 v1 生效。
        ProcessTemplateDetailVo detail = approvalTemplate.readTemplate(templateId);
        assertEquals(v1.getId(), detail.getCurrentVersionId());
        assertEquals(revision.getId(), detail.getUnpublishedVersionId());
        assertEquals(List.of(1, 2), detail.getVersions().stream()
                .map(ProcessTemplate::getVersionNo).toList());
        assertTrue(Boolean.TRUE.equals(detail.getVersions().get(0).getCurrentVersion()));
        assertFalse(Boolean.TRUE.equals(detail.getVersions().get(1).getCurrentVersion()));
        assertEquals(v1.getId(), approvalTemplate.read(v1.getId()).getId());
        assertEquals(ApprovalTemplateSupport.已发布, approvalTemplate.read(v1.getId()).getStatus());
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .anyMatch(candidate -> v1.getId().equals(candidate.getId())));
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .noneMatch(candidate -> revision.getId().equals(candidate.getId())));
        BusinessException unpublishedRejected = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForInitiation(revision.getId()));
        assertEquals("未发布的审批模板不能发起", unpublishedRejected.getMessage());

        // 抄送规则独立：修订不复制抄送行，原 key 的抄送原样保留。
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_cc_rule WHERE process_definition_key = '" + oldKey + "'"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_cc_rule"));

        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, revision.getId());

        assertEquals(revision.getId(), jdbcTemplate.queryForObject(
                "SELECT current_version_id FROM oa_process_template_def WHERE id = ?", Long.class, templateId));
        assertEquals(ApprovalTemplateSupport.已发布, approvalTemplate.read(v1.getId()).getStatus());
        assertEquals(ApprovalTemplateSupport.已发布, approvalTemplate.read(revision.getId()).getStatus());
        assertEquals(v1.getId(), jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process_template WHERE template_id = ? AND version_no = 1",
                Long.class, templateId));
        ProcessTemplateDetailVo afterPublish = approvalTemplate.readTemplate(templateId);
        assertEquals(revision.getId(), afterPublish.getCurrentVersionId());
        assertNull(afterPublish.getUnpublishedVersionId());
        assertFalse(Boolean.TRUE.equals(afterPublish.getVersions().get(0).getCurrentVersion()));
        assertTrue(Boolean.TRUE.equals(afterPublish.getVersions().get(1).getCurrentVersion()));

        // 切换后仅新版本可发起，旧版本链接明确拒绝。
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .anyMatch(candidate -> revision.getId().equals(candidate.getId())));
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .noneMatch(candidate -> v1.getId().equals(candidate.getId())));
        BusinessException oldLink = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForInitiation(v1.getId()));
        assertEquals("审批模板已更新，请核对新版后重新提交", oldLink.getMessage());
        String newKey = jdbcTemplate.queryForObject(
                "SELECT process_definition_key FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, revision.getId());
        assertEquals("visual_" + revision.getId() + "_v2", newKey);
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_cc_rule"));
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process_cc_rule WHERE process_definition_key = '" + newKey + "'"));

        // 已发布版本永久只读：不可保存、删除、改回未发布或再次发布。
        assertFalse(approvalTemplate.canWrite(revision.getId()));
        ProcessTemplate change = new ProcessTemplate();
        change.setId(revision.getId());
        change.setName("企图改已发布");
        change.setStatus(ApprovalTemplateSupport.未发布);
        BusinessException saveRejected = assertThrows(BusinessException.class,
                () -> approvalTemplate.saveUnpublished(change));
        assertEquals("已发布的审批模板不能保存", saveRejected.getMessage());
        BusinessException deleteRejected = assertThrows(BusinessException.class,
                () -> approvalTemplate.removeUnpublished(revision.getId()));
        assertEquals("已发布的审批模板不能删除", deleteRejected.getMessage());
        BusinessException republishRejected = assertThrows(BusinessException.class,
                () -> approvalTemplate.publish(revision.getId(), approvalTemplate.read(revision.getId()).getRevision()));
        assertEquals("已发布的审批模板不能再发布", republishRejected.getMessage());
        assertEquals(ApprovalTemplateSupport.已发布, approvalTemplate.read(revision.getId()).getStatus());
        assertEquals("修订可视化模板", approvalTemplate.read(revision.getId()).getName());
    }

    @Test
    void uploadedRevisionCopiesApproverRulesAndFailureKeepsCurrentVersionAndDraft() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("上传修订模板", "revUploadKey", "版本一审批",
                "revUploadKey.zip", "[{\"field\":\"days\"}]", "{\"form\":{}}");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        String v1Key = approvalTemplate.read(v1.getId()).getProcessDefinitionKey();
        String v1Path = approvalTemplate.read(v1.getId()).getProcessDefinitionPath();
        jdbcTemplate.update("INSERT INTO oa_process_approver_rule "
                + "(process_template_id, task_definition_key, source_type, target_id, is_deleted) "
                + "VALUES (?, 'approval', 'ROLE', 821, 0)", v1.getId());
        insertCcRule(v1Key, "approval", 5L);

        ProcessTemplate revision = processTemplateService.createRevision(templateId);

        ProcessTemplate copied = approvalTemplate.read(revision.getId());
        assertEquals(2, copied.getVersionNo());
        assertEquals(v1Key, copied.getProcessDefinitionKey());
        assertEquals(v1Path, copied.getProcessDefinitionPath());
        assertEquals(ApprovalTemplateSupport.来源_上传, copied.getProcessSource());
        assertEquals("[{\"field\":\"days\"}]", copied.getFormProps());
        assertEquals("{\"form\":{}}", copied.getFormOptions());
        List<java.util.Map<String, Object>> copiedRules = jdbcTemplate.queryForList(
                "SELECT task_definition_key, source_type, target_id FROM oa_process_approver_rule "
                        + "WHERE process_template_id = ? AND is_deleted = 0 ORDER BY task_definition_key",
                revision.getId());
        assertEquals(1, copiedRules.size(), "修订应复制审批人规则");
        assertEquals("approval", copiedRules.get(0).get("task_definition_key"));
        assertEquals("ROLE", copiedRules.get(0).get("source_type"));
        assertEquals(821L, ((Number) copiedRules.get(0).get("target_id")).longValue());
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_approver_rule WHERE process_template_id = " + v1.getId()));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_cc_rule"), "抄送规则不随修订复制或新增");
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_cc_rule WHERE process_definition_key = '" + v1Key + "'"));

        // 发布失败：保留原生效版本与未发布内容。
        ProcessTemplate broken = new ProcessTemplate();
        broken.setId(revision.getId());
        broken.setRevision(revision.getRevision());
        broken.setProcessDefinitionPath("processes/missing-revision.zip");
        approvalTemplate.saveUnpublished(broken);
        BusinessException failed = assertThrows(BusinessException.class,
                () -> approvalTemplate.publish(revision.getId(), approvalTemplate.read(revision.getId()).getRevision()));
        assertEquals(201, failed.getCode());
        assertEquals(templateId, currentVersionId(templateId));
        assertEquals(v1.getId(), currentVersionId(templateId));
        assertEquals(ApprovalTemplateSupport.未发布, approvalTemplate.read(revision.getId()).getStatus());
        assertTrue(approvalTemplate.canWrite(revision.getId()));
        assertEquals("processes/missing-revision.zip", approvalTemplate.read(revision.getId()).getProcessDefinitionPath());
        assertEquals(2, approvalTemplate.readTemplate(templateId).getVersions().size());
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .anyMatch(candidate -> v1.getId().equals(candidate.getId())));
        assertEquals(v1.getId(), approvalTemplate.resolveForInitiation(v1.getId()).template().getId());

        // 修正后重新发布：立即切换，新申请走新版流程，旧版本只读不可再改。
        byte[] v2Zip = singleTaskZip(v1Key, "版本二审批");
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", "revUploadKey.zip", "application/zip", v2Zip));
        ProcessTemplate fixed = new ProcessTemplate();
        fixed.setId(revision.getId());
        fixed.setRevision(approvalTemplate.read(revision.getId()).getRevision());
        fixed.setProcessDefinitionPath(uploaded.processDefinitionPath());
        fixed.setProcessDefinitionKey(uploaded.processDefinitionKey());
        approvalTemplate.saveUnpublished(fixed);
        assertEquals(v1.getId(), currentVersionId(templateId));
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, revision.getId());

        assertEquals(revision.getId(), currentVersionId(templateId));
        assertEquals(ApprovalTemplateSupport.已发布, approvalTemplate.read(v1.getId()).getStatus());
        assertEquals(ApprovalTemplateSupport.已发布, approvalTemplate.read(revision.getId()).getStatus());
        String defV1 = jdbcTemplate.queryForObject(
                "SELECT process_definition_id FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, v1.getId());
        String defV2 = jdbcTemplate.queryForObject(
                "SELECT process_definition_id FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, revision.getId());
        assertNotNull(defV1);
        assertNotNull(defV2);
        assertFalse(defV1.equals(defV2), "新版应部署为独立的流程定义版本");

        SysUser alice = user(2L, "alice", "小艾");
        ProcessFormVo newForm = form(revision.getId());
        approval.startUp(alice, newForm);
        ProcessInstance newInstance = runtimeService.createProcessInstanceQuery()
                .processInstanceBusinessKey(String.valueOf(
                        jdbcTemplate.queryForObject("SELECT MAX(id) FROM oa_process", Long.class)))
                .singleResult();
        assertEquals(defV2, newInstance.getProcessDefinitionId());
        assertEquals("版本二审批", taskService.createTaskQuery()
                .processInstanceId(newInstance.getId()).singleResult().getName());
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_cc_rule WHERE process_definition_key = '" + v1Key + "'"));

        BusinessException oldLink = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForInitiation(v1.getId()));
        assertEquals("审批模板已更新，请核对新版后重新提交", oldLink.getMessage());
        assertThrows(BusinessException.class, () -> approvalTemplate.saveUnpublished(changeName(v1.getId(), "改旧版")));
        assertThrows(BusinessException.class, () -> approvalTemplate.removeUnpublished(v1.getId()));
        assertThrows(BusinessException.class, () -> approvalTemplate.saveUnpublished(
                changeName(revision.getId(), "改新版")));
    }

    @Test
    void concurrentRevisionCreationKeepsSingleUnpublishedVersion() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("并发修订模板", "revConcurrent", "并发审批",
                "revConcurrent.zip", "[]", "{}");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();

        AtomicReference<ProcessTemplate> created = new AtomicReference<>();
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(2, () -> {
            ProcessTemplate revision = processTemplateService.createRevision(templateId);
            if (revision != null) created.compareAndSet(null, revision);
        });

        long failures = errors.stream().filter(error -> error != null).count();
        assertEquals(1, failures, "并发创建只允许一个成功，实际错误: " + errors);
        assertNotNull(created.get(), "应有一个请求成功创建修订");
        Throwable rejected = errors.stream().filter(error -> error != null).findFirst().orElseThrow();
        assertTrue(rejected instanceof BusinessException, "失败应为业务拒绝: " + rejected);
        BusinessException business = (BusinessException) rejected;
        assertEquals(201, business.getCode());
        assertTrue(business.getMessage().contains("已有未发布版本"), business.getMessage());

        assertEquals(2, count("SELECT COUNT(*) FROM oa_process_template WHERE template_id = " + templateId));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_template WHERE template_id = " + templateId
                + " AND status = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_template WHERE template_id = " + templateId
                + " AND version_no = 2"));
        assertEquals(2, count("SELECT COUNT(DISTINCT version_no) FROM oa_process_template "
                + "WHERE template_id = " + templateId));
        assertEquals(v1.getId(), currentVersionId(templateId));

        // 顺序再次创建同样明确拒绝且不产生脏行。
        BusinessException again = assertThrows(BusinessException.class,
                () -> processTemplateService.createRevision(templateId));
        assertEquals(201, again.getCode());
        assertTrue(again.getMessage().contains("已有未发布版本"));
        assertEquals(2, count("SELECT COUNT(*) FROM oa_process_template WHERE template_id = " + templateId));

        // 删除未发布修订后可重新创建，版本号继续递增（含逻辑删除行，不撞唯一索引）。
        approvalTemplate.removeUnpublished(created.get().getId());
        ProcessTemplate next = processTemplateService.createRevision(templateId);
        assertEquals(v1.getId(), currentVersionId(templateId));
        assertFalse(v1.getId().equals(next.getId()));
        assertEquals(3, next.getVersionNo());
    }

    @Test
    void createRevisionLocksExistingVersionsBeforeReading() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("锁序修订模板", "revLockOrder", "锁序审批",
                "revLockOrder.zip", "[]", "{}");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();

        ProcessTemplate revision = ConcurrencyContractSupport.runUnderRowLock(
                jdbcTemplate,
                transactionManager,
                "oa_process_template",
                v1.getId(),
                "创建修订",
                () -> processTemplateService.createRevision(templateId));

        assertNotNull(revision);
        assertEquals(templateId, revision.getTemplateId());
        assertEquals(2, revision.getVersionNo());
    }

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test
    void a06InFlightAndHistoryKeepOldVersionWhileNewAndResubmittedUseCurrentVersion() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("A06版本模板", "revA06", "版本一审批",
                "revA06.zip", "[]", "{}");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        String v1DefinitionId = jdbcTemplate.queryForObject(
                "SELECT process_definition_id FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, v1.getId());
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");

        ProcessFormVo firstForm = form(v1.getId());
        firstForm.setIdempotencyKey("a06-v1-key");
        Approval.StartOutcome first = approval.startUp(alice, firstForm);
        Long firstProcessId = first.processId();
        assertEquals(v1.getId(), processTemplateId(firstProcessId));
        ProcessInstance firstInstance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(first.processInstanceId()).singleResult();
        assertEquals(v1DefinitionId, firstInstance.getProcessDefinitionId());
        Task firstTask = taskService.createTaskQuery()
                .processInstanceId(first.processInstanceId()).singleResult();
        assertEquals("版本一审批", firstTask.getName());

        // 修订并发布 V2（同流程 key、新任务名）。
        ProcessTemplate revision = processTemplateService.createRevision(templateId);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", "revA06.zip", "application/zip", singleTaskZip("revA06", "版本二审批")));
        ProcessTemplate v2Update = new ProcessTemplate();
        v2Update.setId(revision.getId());
        v2Update.setRevision(revision.getRevision());
        v2Update.setProcessDefinitionKey(uploaded.processDefinitionKey());
        v2Update.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(v2Update);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, revision.getId());
        assertEquals(revision.getId(), currentVersionId(templateId));
        String v2DefinitionId = jdbcTemplate.queryForObject(
                "SELECT process_definition_id FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, revision.getId());
        assertFalse(v1DefinitionId.equals(v2DefinitionId));

        // 在途审批继续用原版定义与冻结任务名，并能在切换后正常通过；历史行绑定仍是原版本 id。
        Task inflightTask = taskService.createTaskQuery()
                .processInstanceId(first.processInstanceId()).singleResult();
        assertEquals("版本一审批", inflightTask.getName());
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(firstProcessId);
        decision.setTaskId(inflightTask.getId());
        decision.setStatus(1);
        approval.approve(zhangsan, decision);
        assertEquals(审批通过, processStatus(firstProcessId));
        assertEquals(v1.getId(), processTemplateId(firstProcessId));
        assertEquals(1, approvalListReader.started(new Page<>(1, 10), alice).getRecords().stream()
                .filter(row -> row.getId().equals(firstProcessId) && row.getStatus() == 审批通过)
                .count());

        // 同一次提交重试（同幂等键、携带旧模板 id）优先识别已受理请求，不因切版拒绝或重复发起。
        long beforeReplay = count("SELECT COUNT(*) FROM oa_process");
        ProcessFormVo replay = form(v1.getId());
        replay.setIdempotencyKey("a06-v1-key");
        Approval.StartOutcome replayed = approval.startUp(alice, replay);
        assertEquals(firstProcessId, replayed.processId());
        assertEquals(beforeReplay, count("SELECT COUNT(*) FROM oa_process"));

        // 旧版本新申请被拒（不落审批行）；新申请用当前生效版本。
        ProcessFormVo oldVersionStart = form(v1.getId());
        oldVersionStart.setIdempotencyKey("a06-old-new");
        BusinessException rejectedOld = assertThrows(BusinessException.class,
                () -> approval.startUp(alice, oldVersionStart));
        assertEquals(201, rejectedOld.getCode());
        assertEquals("审批模板已更新，请核对新版后重新提交", rejectedOld.getMessage());
        assertEquals(beforeReplay, count("SELECT COUNT(*) FROM oa_process"));

        ProcessFormVo newForm = form(revision.getId());
        newForm.setIdempotencyKey("a06-v2-key");
        Approval.StartOutcome second = approval.startUp(alice, newForm);
        assertEquals(revision.getId(), processTemplateId(second.processId()));
        ProcessInstance secondInstance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(second.processInstanceId()).singleResult();
        assertEquals(v2DefinitionId, secondInstance.getProcessDefinitionId());
        assertEquals("版本二审批", taskService.createTaskQuery()
                .processInstanceId(second.processInstanceId()).singleResult().getName());

        // 拒绝后重新提交按新申请使用当前生效版本。
        Task secondTask = taskService.createTaskQuery()
                .processInstanceId(second.processInstanceId()).singleResult();
        ApprovalVo reject = new ApprovalVo();
        reject.setProcessId(second.processId());
        reject.setTaskId(secondTask.getId());
        reject.setStatus(-1);
        approval.approve(zhangsan, reject);
        assertEquals(-1, processStatus(second.processId()));

        ProcessFormVo resubmitAfterReject = form(revision.getId());
        resubmitAfterReject.setIdempotencyKey("a06-v2-reject-resubmit");
        Approval.StartOutcome third = approval.startUp(alice, resubmitAfterReject);
        assertEquals(revision.getId(), processTemplateId(third.processId()));
        ProcessInstance thirdInstance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(third.processInstanceId()).singleResult();
        assertEquals(v2DefinitionId, thirdInstance.getProcessDefinitionId());

        // 撤回后重新提交同样按当前生效版本发起。
        approval.withdraw(alice, third.processId());
        assertEquals(-2, processStatus(third.processId()));
        ProcessFormVo resubmitAfterWithdraw = form(revision.getId());
        resubmitAfterWithdraw.setIdempotencyKey("a06-v2-withdraw-resubmit");
        Approval.StartOutcome fourth = approval.startUp(alice, resubmitAfterWithdraw);
        assertEquals(revision.getId(), processTemplateId(fourth.processId()));
        assertEquals("版本二审批", taskService.createTaskQuery()
                .processInstanceId(fourth.processInstanceId()).singleResult().getName());

        // 旧历史仍绑定原版本，新申请与重提都绑定新版。
        assertEquals(v1.getId(), processTemplateId(firstProcessId));
        assertEquals(v1.getId(), approvalTemplate.read(v1.getId()).getId());
        assertEquals(revision.getId(), processTemplateId(second.processId()));
        assertEquals(revision.getId(), processTemplateId(third.processId()));
        assertEquals(revision.getId(), processTemplateId(fourth.processId()));
    }

    @Test
    void revisionEndpointReturnsNewVersionAndRejectsSecondUnpublished() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("接口修订模板", "revApi", "接口审批",
                "revApi.zip", "[]", "{}");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        String token = authTokens.token(adminId, "admin");

        String response = mockMvc.perform(post("/admin/process/processTemplate/template/"
                        + v1.getTemplateId() + "/revision").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.versionNo").value(2))
                .andExpect(jsonPath("$.data.status").value(0))
                .andReturn().getResponse().getContentAsString();
        Number revisionId = new tools.jackson.databind.ObjectMapper()
                .readTree(response).get("data").get("id").asLong();
        assertEquals(v1.getId(), currentVersionId(v1.getTemplateId()));
        assertEquals(ApprovalTemplateSupport.未发布, approvalTemplate.read(revisionId.longValue()).getStatus());

        mockMvc.perform(post("/admin/process/processTemplate/template/"
                        + v1.getTemplateId() + "/revision").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("已有未发布版本，请先编辑或删除"));
        assertEquals(2, count("SELECT COUNT(*) FROM oa_process_template WHERE template_id = " + v1.getTemplateId()));
    }

    // ---------------------------------------------------------------- fixtures

    private ProcessTemplate saveVisualTemplate(
            String name, String formProps, String formOptions, String design) {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setIconUrl("icons/visual.png");
        template.setProcessTypeId(1L);
        template.setDescription("可视化修订模板说明");
        template.setFormProps(formProps);
        template.setFormOptions(formOptions);
        template.setProcessSource(ApprovalTemplateSupport.来源_可视化);
        template.setDesignDefinition(design);
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private ProcessTemplate saveUploadedTemplate(
            String name, String key, String taskName, String fileName,
            String formProps, String formOptions) throws IOException {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setIconUrl("icons/upload.png");
        template.setProcessTypeId(1L);
        template.setDescription("上传修订模板说明");
        template.setFormProps(formProps);
        template.setFormOptions(formOptions);
        template.setProcessSource(ApprovalTemplateSupport.来源_上传);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", fileName, "application/zip", singleTaskZip(key, taskName)));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private void insertCcRule(String processDefinitionKey, String taskKey, Long userId) {
        jdbcTemplate.update("INSERT INTO oa_process_cc_rule "
                + "(process_definition_key, task_definition_key, user_id, is_deleted) "
                + "VALUES (?, ?, ?, 0)", processDefinitionKey, taskKey, userId);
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

    private static ProcessTemplate changeName(Long id, String name) {
        ProcessTemplate change = new ProcessTemplate();
        change.setId(id);
        change.setName(name);
        return change;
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
