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
 * 审批设计器 05/20（#570，ADR 0093）：历史版本查看与恢复。
 *
 * <p>覆盖：历史版本列表/详情呈现原表单、流程步骤与审批人规则并识别当前版本与恢复来源；
 * 从 V3 恢复 V2 内容经组织、字段兼容性与流程校验后发布 V4 并保留来源与操作记录；
 * 校验失败不切换、旧版本与在途实例不改写，以及单一未发布版本约束（A07）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class TemplateRestoreContractTest {

    private static final int 审批通过 = 2;
    private static final String FORM_WITH_AMOUNT = """
            [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
              "props":{"precision":2}}]
            """;
    private static final String FORM_WITH_REASON = """
            [{"type":"input","field":"reason","title":"报销事由"}]
            """;
    private static final String DESIGN_V1 = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"一级审批",
               "approver":{"sourceType":"DEPT_LEADER"},"position":{"x":0,"y":0}}
            ]}
            """;
    private static final String DESIGN_V2 = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"},"position":{"x":0,"y":0}},
              {"id":"cond_1","type":"CONDITION","name":"金额分流","branches":[
                {"id":"branch_1","name":"大额加审","groups":[{"conditions":[
                  {"field":"amount","operator":"GT","value":"5000"}]}],
                 "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"ROLE","targetId":821},"position":{"x":0,"y":0}}]}
              ],"defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]},
               "position":{"x":0,"y":100}}
            ]}
            """;
    private static final String DESIGN_V3 = """
            {"version":1,"nodes":[
              {"id":"node_3","type":"APPROVAL","name":"终审",
               "approver":{"sourceType":"USER","targetId":3},"position":{"x":0,"y":0}}
            ]}
            """;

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
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }

    @AfterEach
    void clearRestoreState() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        jdbcTemplate.update("UPDATE sys_role SET is_deleted = 0 WHERE id IN (821, 822, 823, 825)");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id >= 100");
    }

    @Test
    void historyVersionsExposeContentAndRestoringV2PublishesV4WithoutRewritingOldVersions() throws Exception {
        ProcessTemplate v1 = saveVisualTemplate("恢复模板", FORM_WITH_AMOUNT, "{\"form\":{\"labelWidth\":\"120px\"}}", DESIGN_V1);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();

        ProcessTemplate v2 = nextVisualVersion(templateId, FORM_WITH_AMOUNT, "{\"form\":{\"labelWidth\":\"140px\"}}", DESIGN_V2);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v2.getId());
        ProcessTemplate v3 = nextVisualVersion(templateId, FORM_WITH_REASON, "{\"form\":{}}", DESIGN_V3);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v3.getId());
        assertEquals(v3.getId(), currentVersionId(templateId));

        // 在途实例按 V3 发起：后续恢复/发布不得改写其版本绑定与任务。
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        Approval.StartOutcome inflight = approval.startUp(alice, form(v3.getId()));
        Long inflightProcessId = inflight.processId();
        assertEquals(v3.getId(), processTemplateId(inflightProcessId));
        String v3DefinitionId = publicationDefinitionId(v3.getId());
        ProcessInstance inflightInstance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(inflight.processInstanceId()).singleResult();
        assertEquals(v3DefinitionId, inflightInstance.getProcessDefinitionId());
        Task inflightTask = taskService.createTaskQuery()
                .processInstanceId(inflight.processInstanceId()).singleResult();
        assertEquals("终审", inflightTask.getName());

        // 历史列表/详情：原表单、流程设计、规则与当前版本标识都可见。
        ProcessTemplateDetailVo history = approvalTemplate.readTemplate(templateId);
        assertEquals(v3.getId(), history.getCurrentVersionId());
        assertNull(history.getUnpublishedVersionId());
        assertEquals(List.of(1, 2, 3), history.getVersions().stream()
                .map(ProcessTemplate::getVersionNo).toList());
        ProcessTemplate historyV2 = history.getVersions().get(1);
        assertEquals(v2.getId(), historyV2.getId());
        assertEquals(FORM_WITH_AMOUNT, historyV2.getFormProps());
        assertEquals("{\"form\":{\"labelWidth\":\"140px\"}}", historyV2.getFormOptions());
        assertEquals(DESIGN_V2, historyV2.getDesignDefinition());
        assertEquals(ApprovalTemplateSupport.来源_可视化, historyV2.getProcessSource());
        assertNull(historyV2.getRestoredFromVersionId());
        assertNull(historyV2.getRestoredFromVersionNo());
        assertFalse(Boolean.TRUE.equals(historyV2.getCurrentVersion()));
        assertTrue(Boolean.TRUE.equals(history.getVersions().get(2).getCurrentVersion()));

        // 从 V3 当前版本恢复 V2 的历史内容：生成未发布的 V4，记录来源，不切换当前生效版本。
        ProcessTemplate v4 = processTemplateService.restoreVersion(templateId, v2.getId());
        assertNotNull(v4.getId());
        assertFalse(v2.getId().equals(v4.getId()));
        assertEquals(templateId, v4.getTemplateId());
        assertEquals(4, v4.getVersionNo());
        assertEquals(ApprovalTemplateSupport.未发布, v4.getStatus());
        assertEquals(v2.getId(), v4.getRestoredFromVersionId());
        assertEquals(2, v4.getRestoredFromVersionNo());
        assertEquals(FORM_WITH_AMOUNT, v4.getFormProps());
        assertEquals("{\"form\":{\"labelWidth\":\"140px\"}}", v4.getFormOptions());
        assertEquals(DESIGN_V2, v4.getDesignDefinition());
        assertFalse(Boolean.TRUE.equals(v4.getAvailableForInitiation()));
        assertEquals(v3.getId(), currentVersionId(templateId));

        ProcessTemplateDetailVo withDraft = approvalTemplate.readTemplate(templateId);
        assertEquals(v3.getId(), withDraft.getCurrentVersionId());
        assertEquals(v4.getId(), withDraft.getUnpublishedVersionId());
        assertEquals(List.of(1, 2, 3, 4), withDraft.getVersions().stream()
                .map(ProcessTemplate::getVersionNo).toList());
        ProcessTemplate draftV4 = withDraft.getVersions().get(3);
        assertEquals(v2.getId(), draftV4.getRestoredFromVersionId());
        assertEquals(2, draftV4.getRestoredFromVersionNo());
        assertEquals(DESIGN_V2, draftV4.getDesignDefinition());
        assertEquals(FORM_WITH_AMOUNT, draftV4.getFormProps());
        assertTrue(Boolean.TRUE.equals(withDraft.getVersions().get(2).getCurrentVersion()));
        assertFalse(Boolean.TRUE.equals(draftV4.getCurrentVersion()));

        // 历史版本内容与状态保持不变；V3 仍是当前生效版本且可发起。
        ProcessTemplate untouchedV2 = approvalTemplate.read(v2.getId());
        assertEquals(ApprovalTemplateSupport.已发布, untouchedV2.getStatus());
        assertEquals(DESIGN_V2, untouchedV2.getDesignDefinition());
        assertEquals(FORM_WITH_AMOUNT, untouchedV2.getFormProps());
        ProcessTemplate untouchedV3 = approvalTemplate.read(v3.getId());
        assertEquals(ApprovalTemplateSupport.已发布, untouchedV3.getStatus());
        assertEquals(DESIGN_V3, untouchedV3.getDesignDefinition());
        assertEquals(FORM_WITH_REASON, untouchedV3.getFormProps());
        assertEquals(v3.getId(), approvalTemplate.resolveForInitiation(v3.getId()).template().getId());
        assertEquals(v3.getId(), processTemplateId(inflightProcessId));

        // 正常发布流程核验组织、字段兼容性与流程有效性后发布 V4：立即切换，保留来源与 V3 生效记录。
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v4.getId());
        assertEquals(v4.getId(), currentVersionId(templateId));
        ProcessTemplate publishedV4 = approvalTemplate.read(v4.getId());
        assertEquals(ApprovalTemplateSupport.已发布, publishedV4.getStatus());
        assertEquals(v2.getId(), publishedV4.getRestoredFromVersionId());
        assertEquals(2, publishedV4.getRestoredFromVersionNo());
        assertNotNull(publicationDefinitionId(v4.getId()));
        assertEquals("visual_" + v4.getId() + "_v4", jdbcTemplate.queryForObject(
                "SELECT process_definition_key FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, v4.getId()));

        ProcessTemplateDetailVo afterPublish = approvalTemplate.readTemplate(templateId);
        assertEquals(v4.getId(), afterPublish.getCurrentVersionId());
        assertNull(afterPublish.getUnpublishedVersionId());
        assertEquals(List.of(1, 2, 3, 4), afterPublish.getVersions().stream()
                .map(ProcessTemplate::getVersionNo).toList());
        ProcessTemplate historyV3 = afterPublish.getVersions().get(2);
        assertEquals(ApprovalTemplateSupport.已发布, historyV3.getStatus());
        assertFalse(Boolean.TRUE.equals(historyV3.getCurrentVersion()));
        assertEquals(DESIGN_V3, historyV3.getDesignDefinition());
        assertTrue(Boolean.TRUE.equals(afterPublish.getVersions().get(3).getCurrentVersion()));
        assertEquals(v2.getId(), afterPublish.getVersions().get(3).getRestoredFromVersionId());
        assertEquals(2, afterPublish.getVersions().get(3).getRestoredFromVersionNo());

        // 旧版本与在途实例不改写：在途仍绑定 V3 并使用 V3 定义，可继续处理；新申请走 V4。
        assertEquals(v3.getId(), processTemplateId(inflightProcessId));
        assertEquals(v3DefinitionId, runtimeService.createProcessInstanceQuery()
                .processInstanceId(inflight.processInstanceId()).singleResult()
                .getProcessDefinitionId());
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(inflightProcessId);
        decision.setTaskId(inflightTask.getId());
        decision.setStatus(1);
        approval.approve(zhangsan, decision);
        assertEquals(审批通过, processStatus(inflightProcessId));
        assertEquals(v3.getId(), processTemplateId(inflightProcessId));
        assertEquals(1, approvalListReader.started(new Page<>(1, 10), alice).getRecords().stream()
                .filter(row -> row.getId().equals(inflightProcessId) && row.getStatus() == 审批通过)
                .count());

        ProcessFormVo newForm = form(v4.getId());
        newForm.setFormValues("{\"formData\":{\"amount\":\"100\"},\"formShowData\":{\"amount\":\"100\"}}");
        newForm.setIdempotencyKey("restore-v4-new-start");
        SysUser lisi = user(4L, "lisi", "李四");
        Approval.StartOutcome fresh = approval.startUp(lisi, newForm);
        assertEquals(v4.getId(), processTemplateId(fresh.processId()));
        assertEquals(publicationDefinitionId(v4.getId()), runtimeService.createProcessInstanceQuery()
                .processInstanceId(fresh.processInstanceId()).singleResult().getProcessDefinitionId());
        BusinessException oldLink = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForInitiation(v3.getId()));
        assertEquals("审批模板已更新，请核对新版后重新提交", oldLink.getMessage());
    }

    @Test
    void restoredVersionPublishFailureKeepsCurrentAndDraftUntilValidationPasses() throws Exception {
        ProcessTemplate v1 = saveVisualTemplate("恢复校验模板", FORM_WITH_AMOUNT, "{}", DESIGN_V1);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        ProcessTemplate v2 = nextVisualVersion(templateId, FORM_WITH_AMOUNT, "{}", DESIGN_V2);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v2.getId());
        ProcessTemplate v3 = nextVisualVersion(templateId, FORM_WITH_REASON, "{}", DESIGN_V3);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v3.getId());
        assertEquals(v3.getId(), currentVersionId(templateId));

        ProcessTemplate v4 = processTemplateService.restoreVersion(templateId, v2.getId());
        assertEquals(v3.getId(), currentVersionId(templateId));
        assertEquals(ApprovalTemplateSupport.未发布, approvalTemplate.read(v4.getId()).getStatus());

        // 字段兼容性校验失败：设计引用 amount，但恢复草稿移除该字段 -> 拒绝发布且不切换。
        ProcessTemplate removeField = new ProcessTemplate();
        removeField.setId(v4.getId());
        removeField.setRevision(approvalTemplate.read(v4.getId()).getRevision());
        removeField.setFormProps("[]");
        approvalTemplate.saveUnpublished(removeField);
        BusinessException fieldFailure = assertThrows(BusinessException.class,
                () -> approvalTemplate.publish(v4.getId(), approvalTemplate.read(v4.getId()).getRevision()));
        assertEquals(201, fieldFailure.getCode());
        assertTrue(fieldFailure.getMessage().contains("条件字段[amount]不存在"), fieldFailure.getMessage());
        assertEquals(v3.getId(), currentVersionId(templateId));
        assertEquals(ApprovalTemplateSupport.未发布, approvalTemplate.read(v4.getId()).getStatus());
        assertTrue(approvalTemplate.canWrite(v4.getId()));
        assertEquals("[]", approvalTemplate.read(v4.getId()).getFormProps());
        assertEquals(v2.getId(), approvalTemplate.read(v4.getId()).getRestoredFromVersionId());

        // 流程有效性校验失败：没有审批节点 -> 拒绝发布且保留草稿可修改。
        ProcessTemplate emptyDesign = new ProcessTemplate();
        emptyDesign.setId(v4.getId());
        emptyDesign.setRevision(approvalTemplate.read(v4.getId()).getRevision());
        emptyDesign.setFormProps(FORM_WITH_AMOUNT);
        emptyDesign.setDesignDefinition("{\"version\":1,\"nodes\":[]}");
        approvalTemplate.saveUnpublished(emptyDesign);
        BusinessException processFailure = assertThrows(BusinessException.class,
                () -> approvalTemplate.publish(v4.getId(), approvalTemplate.read(v4.getId()).getRevision()));
        assertEquals(201, processFailure.getCode());
        assertEquals("流程至少需要一个审批节点", processFailure.getMessage());
        assertEquals(v3.getId(), currentVersionId(templateId));
        assertEquals(ApprovalTemplateSupport.未发布, approvalTemplate.read(v4.getId()).getStatus());
        assertEquals("{\"version\":1,\"nodes\":[]}", approvalTemplate.read(v4.getId()).getDesignDefinition());

        // 组织校验失败：V2 引用的角色已删除 -> 拒绝发布且不切换。
        ProcessTemplate restoreV2Content = new ProcessTemplate();
        restoreV2Content.setId(v4.getId());
        restoreV2Content.setRevision(approvalTemplate.read(v4.getId()).getRevision());
        restoreV2Content.setFormProps(FORM_WITH_AMOUNT);
        restoreV2Content.setDesignDefinition(DESIGN_V2);
        approvalTemplate.saveUnpublished(restoreV2Content);
        jdbcTemplate.update("UPDATE sys_role SET is_deleted = 1 WHERE id = 821");
        BusinessException orgFailure = assertThrows(BusinessException.class,
                () -> approvalTemplate.publish(v4.getId(), approvalTemplate.read(v4.getId()).getRevision()));
        assertEquals(201, orgFailure.getCode());
        assertTrue(orgFailure.getMessage().contains("角色不存在"), orgFailure.getMessage());
        assertEquals(v3.getId(), currentVersionId(templateId));
        assertEquals(ApprovalTemplateSupport.未发布, approvalTemplate.read(v4.getId()).getStatus());
        assertEquals(v2.getId(), approvalTemplate.read(v4.getId()).getRestoredFromVersionId());
        assertEquals(2, approvalTemplate.read(v4.getId()).getRestoredFromVersionNo());
        // 历史版本与发布记录未被校验失败改写。
        assertEquals(ApprovalTemplateSupport.已发布, approvalTemplate.read(v2.getId()).getStatus());
        assertEquals(ApprovalTemplateSupport.已发布, approvalTemplate.read(v3.getId()).getStatus());
        assertEquals(DESIGN_V2, approvalTemplate.read(v2.getId()).getDesignDefinition());

        // 修复组织后按正常流程发布成功：切换 V4，保留恢复来源与 V3 历史记录。
        jdbcTemplate.update("UPDATE sys_role SET is_deleted = 0 WHERE id = 821");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v4.getId());
        assertEquals(v4.getId(), currentVersionId(templateId));
        assertEquals(ApprovalTemplateSupport.已发布, approvalTemplate.read(v4.getId()).getStatus());
        assertEquals(v2.getId(), approvalTemplate.read(v4.getId()).getRestoredFromVersionId());
        assertEquals(2, approvalTemplate.read(v4.getId()).getRestoredFromVersionNo());
        ProcessTemplateDetailVo detail = approvalTemplate.readTemplate(templateId);
        assertEquals(4, detail.getVersions().size());
        assertFalse(Boolean.TRUE.equals(detail.getVersions().get(2).getCurrentVersion()));
        assertEquals(ApprovalTemplateSupport.已发布, detail.getVersions().get(2).getStatus());
        assertTrue(Boolean.TRUE.equals(detail.getVersions().get(3).getCurrentVersion()));
    }

    @Test
    void restoreUsesSingleUnpublishedSlotAndCopiesApproverRulesAndSource() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("恢复上传模板", "restoreUpload", "上传版本一审批",
                "restoreUpload.zip");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        jdbcTemplate.update("INSERT INTO oa_process_approver_rule "
                + "(process_template_id, task_definition_key, source_type, target_id, is_deleted) "
                + "VALUES (?, 'approval', 'ROLE', 821, 0)", v1.getId());
        ProcessTemplate v2 = nextUploadedVersion(templateId, "restoreUpload", "上传版本二审批");
        // 修订已复制 V1 的规则；把 V2 规则改成部门负责人以区分两个历史版本的规则内容。
        jdbcTemplate.update("UPDATE oa_process_approver_rule SET source_type = 'DEPT_LEADER', "
                + "target_id = NULL WHERE process_template_id = ?", v2.getId());
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v2.getId());
        assertEquals(v2.getId(), currentVersionId(templateId));

        // 历史详情呈现每版本审批人规则与流程来源。
        ProcessTemplateDetailVo history = approvalTemplate.readTemplate(templateId);
        ProcessTemplate historyV1 = history.getVersions().get(0);
        assertEquals(ApprovalTemplateSupport.来源_上传, historyV1.getProcessSource());
        assertEquals(1, historyV1.getApproverRules().size());
        assertEquals("approval", historyV1.getApproverRules().get(0).getTaskDefinitionKey());
        assertEquals("ROLE", historyV1.getApproverRules().get(0).getSourceType());
        assertEquals(821L, historyV1.getApproverRules().get(0).getTargetId());
        ProcessTemplate historyV2 = history.getVersions().get(1);
        assertEquals("DEPT_LEADER", historyV2.getApproverRules().get(0).getSourceType());
        assertTrue(Boolean.TRUE.equals(historyV2.getCurrentVersion()));

        // 撤销当前版本的来源：从 V1 恢复生成 V3（未发布），复制 V1 的表单与规则并记录来源。
        ProcessTemplate v3 = processTemplateService.restoreVersion(templateId, v1.getId());
        assertEquals(3, v3.getVersionNo());
        assertEquals(ApprovalTemplateSupport.未发布, v3.getStatus());
        assertEquals(v1.getId(), v3.getRestoredFromVersionId());
        assertEquals(1, v3.getRestoredFromVersionNo());
        assertEquals("restoreUpload", v3.getProcessDefinitionKey());
        assertEquals(approvalTemplate.read(v1.getId()).getProcessDefinitionPath(),
                v3.getProcessDefinitionPath());
        ProcessTemplate savedDraft = approvalTemplate.read(v3.getId());
        assertEquals(1, savedDraft.getApproverRules().size());
        assertEquals("ROLE", savedDraft.getApproverRules().get(0).getSourceType());
        assertEquals(821L, savedDraft.getApproverRules().get(0).getTargetId());
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_approver_rule WHERE process_template_id = "
                + v1.getId()));
        assertEquals(v2.getId(), currentVersionId(templateId));

        // 单一未发布版本约束（A07）：已有未发布版本时恢复与修订都被明确拒绝（201）。
        BusinessException duplicateRestore = assertThrows(BusinessException.class,
                () -> processTemplateService.restoreVersion(templateId, v1.getId()));
        assertEquals(201, duplicateRestore.getCode());
        assertEquals("已有未发布版本，请先编辑或删除", duplicateRestore.getMessage());
        BusinessException duplicateRevision = assertThrows(BusinessException.class,
                () -> processTemplateService.createRevision(templateId));
        assertEquals(201, duplicateRevision.getCode());
        assertEquals("已有未发布版本，请先编辑或删除", duplicateRevision.getMessage());
        assertEquals(3, count("SELECT COUNT(*) FROM oa_process_template WHERE template_id = " + templateId));

        // 来源/目标校验：当前生效版本无需恢复、未发布版本/不存在或跨模板版本被拒。
        approvalTemplate.removeUnpublished(v3.getId());
        BusinessException currentRejected = assertThrows(BusinessException.class,
                () -> processTemplateService.restoreVersion(templateId, v2.getId()));
        assertEquals(201, currentRejected.getCode());
        assertEquals("当前生效版本无需恢复，请直接创建新版本", currentRejected.getMessage());

        ProcessTemplate other = saveUploadedTemplate("其他模板", "restoreOther", "其他审批",
                "restoreOther.zip");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, other.getId());
        BusinessException foreignRejected = assertThrows(BusinessException.class,
                () -> processTemplateService.restoreVersion(templateId, other.getId()));
        assertEquals(201, foreignRejected.getCode());
        assertEquals("历史版本不存在或不属于该模板", foreignRejected.getMessage());
        BusinessException missingRejected = assertThrows(BusinessException.class,
                () -> processTemplateService.restoreVersion(templateId, 999999L));
        assertEquals(201, missingRejected.getCode());
        assertEquals("历史版本不存在或不属于该模板", missingRejected.getMessage());
        ProcessTemplate unpublishedV1 = saveUploadedTemplate("未发布模板", "restoreUnpub", "未发布审批",
                "restoreUnpub.zip");
        BusinessException unpublishedRejected = assertThrows(BusinessException.class,
                () -> processTemplateService.restoreVersion(unpublishedV1.getTemplateId(), unpublishedV1.getId()));
        assertEquals(201, unpublishedRejected.getCode());
        assertEquals("已有未发布版本，请先编辑或删除", unpublishedRejected.getMessage());
    }

    @Test
    void concurrentRestoreKeepsSingleUnpublishedVersion() throws Exception {
        ProcessTemplate v1 = saveVisualTemplate("并发恢复模板", FORM_WITH_AMOUNT, "{}", DESIGN_V1);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        ProcessTemplate v2 = nextVisualVersion(templateId, FORM_WITH_REASON, "{}", DESIGN_V3);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v2.getId());

        AtomicReference<ProcessTemplate> created = new AtomicReference<>();
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(2, () -> {
            ProcessTemplate restored = processTemplateService.restoreVersion(templateId, v1.getId());
            if (restored != null) created.compareAndSet(null, restored);
        });

        long failures = errors.stream().filter(error -> error != null).count();
        assertEquals(1, failures, "并发恢复只允许一个成功，实际错误: " + errors);
        assertNotNull(created.get(), "应有一个请求成功恢复历史版本");
        Throwable rejected = errors.stream().filter(error -> error != null).findFirst().orElseThrow();
        assertTrue(rejected instanceof BusinessException, "失败应为业务拒绝: " + rejected);
        BusinessException business = (BusinessException) rejected;
        assertEquals(201, business.getCode());
        assertTrue(business.getMessage().contains("已有未发布版本"), business.getMessage());
        assertEquals(2, count("SELECT COUNT(*) FROM oa_process_template WHERE template_id = " + templateId
                + " AND status = 1"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_template WHERE template_id = " + templateId
                + " AND status = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_template WHERE template_id = " + templateId
                + " AND version_no = 3"));
        assertEquals(v2.getId(), currentVersionId(templateId));
    }

    @Test
    void restoreLocksExistingVersionsBeforeReading() throws Exception {
        ProcessTemplate v1 = saveVisualTemplate("锁序恢复模板", FORM_WITH_AMOUNT, "{}", DESIGN_V1);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        ProcessTemplate v2 = nextVisualVersion(templateId, FORM_WITH_REASON, "{}", DESIGN_V3);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v2.getId());

        ProcessTemplate restored = ConcurrencyContractSupport.runUnderRowLock(
                jdbcTemplate,
                transactionManager,
                "oa_process_template",
                v1.getId(),
                "恢复历史版本",
                () -> processTemplateService.restoreVersion(templateId, v1.getId()));

        assertNotNull(restored);
        assertEquals(templateId, restored.getTemplateId());
        assertEquals(3, restored.getVersionNo());
        assertEquals(v1.getId(), restored.getRestoredFromVersionId());
        assertEquals(v1.getVersionNo(), restored.getRestoredFromVersionNo());
    }

    @Test
    void restoreEndpointCreatesDraftAndRejectsSecondUnpublishedVersion() throws Exception {
        ProcessTemplate v1 = saveVisualTemplate("接口恢复模板", FORM_WITH_AMOUNT, "{}", DESIGN_V1);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        Long templateId = v1.getTemplateId();
        ProcessTemplate v2 = nextVisualVersion(templateId, FORM_WITH_REASON, "{}", DESIGN_V3);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v2.getId());
        Long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        String token = authTokens.token(adminId, "admin");

        String response = mockMvc.perform(post("/admin/process/processTemplate/template/"
                        + templateId + "/restore/" + v1.getId()).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.versionNo").value(3))
                .andExpect(jsonPath("$.data.status").value(0))
                .andExpect(jsonPath("$.data.restoredFromVersionId").value(v1.getId()))
                .andExpect(jsonPath("$.data.restoredFromVersionNo").value(1))
                .andReturn().getResponse().getContentAsString();
        Number restoredId = new tools.jackson.databind.ObjectMapper()
                .readTree(response).get("data").get("id").asLong();
        assertEquals(v2.getId(), currentVersionId(templateId));
        assertEquals(ApprovalTemplateSupport.未发布, approvalTemplate.read(restoredId.longValue()).getStatus());
        assertEquals(v1.getId(), approvalTemplate.read(restoredId.longValue()).getRestoredFromVersionId());

        mockMvc.perform(post("/admin/process/processTemplate/template/"
                        + templateId + "/restore/" + v1.getId()).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("已有未发布版本，请先编辑或删除"));
        assertEquals(3, count("SELECT COUNT(*) FROM oa_process_template WHERE template_id = " + templateId));
    }

    // ---------------------------------------------------------------- fixtures

    private ProcessTemplate saveVisualTemplate(
            String name, String formProps, String formOptions, String design) {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setIconUrl("icons/visual.png");
        template.setProcessTypeId(1L);
        template.setDescription("恢复模板说明");
        template.setFormProps(formProps);
        template.setFormOptions(formOptions);
        template.setProcessSource(ApprovalTemplateSupport.来源_可视化);
        template.setDesignDefinition(design);
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private ProcessTemplate nextVisualVersion(
            Long templateId, String formProps, String formOptions, String design) {
        ProcessTemplate revision = processTemplateService.createRevision(templateId);
        ProcessTemplate change = new ProcessTemplate();
        change.setId(revision.getId());
        change.setRevision(revision.getRevision());
        change.setFormProps(formProps);
        change.setFormOptions(formOptions);
        change.setDesignDefinition(design);
        approvalTemplate.saveUnpublished(change);
        return approvalTemplate.read(revision.getId());
    }

    private ProcessTemplate saveUploadedTemplate(
            String name, String key, String taskName, String fileName) throws IOException {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setIconUrl("icons/upload.png");
        template.setProcessTypeId(1L);
        template.setDescription("恢复上传模板说明");
        template.setFormProps("[]");
        template.setFormOptions("{}");
        template.setProcessSource(ApprovalTemplateSupport.来源_上传);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", fileName, "application/zip", singleTaskZip(key, taskName)));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private ProcessTemplate nextUploadedVersion(Long templateId, String key, String taskName)
            throws IOException {
        ProcessTemplate revision = processTemplateService.createRevision(templateId);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", key + ".zip", "application/zip", singleTaskZip(key, taskName)));
        ProcessTemplate change = new ProcessTemplate();
        change.setId(revision.getId());
        change.setRevision(revision.getRevision());
        change.setProcessDefinitionKey(uploaded.processDefinitionKey());
        change.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(change);
        return approvalTemplate.read(revision.getId());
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

    private String publicationDefinitionId(Long templateId) {
        return jdbcTemplate.queryForObject(
                "SELECT process_definition_id FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, templateId);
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
