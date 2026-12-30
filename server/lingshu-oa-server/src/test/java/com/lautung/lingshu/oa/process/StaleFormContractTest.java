package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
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
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批设计器 06/20（#571，ADR 0093）：过期表单处理与提交幂等。
 *
 * <p>覆盖：V2 打开、V3 生效后首次提交旧版本 201 明确拒绝且无落库；伪造新版 id 仍按新版必填
 * 规则拒绝；旧版本链接读取提示更新、只读解析接口返回当前生效版本与新版表单；已受理请求
 * 同键在切版后重试仍返回原审批（不重复发起、在途保留原版）；拒绝/撤回后重提属于新申请，
 * 旧版本 id 仍拒绝、当前版本 id 发起并绑定 V3。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class StaleFormContractTest {

    private static final String V1_FORM_PROPS = """
            [{"type":"input","field":"reason","title":"事由","$required":true}]
            """;
    private static final String V2_FORM_PROPS = """
            [{"type":"input","field":"reason","title":"事由","$required":true},
             {"type":"input","field":"days","title":"天数"}]
            """;
    private static final String V3_FORM_PROPS = """
            [{"type":"input","field":"reason","title":"事由（新版）","$required":true},
             {"type":"inputNumber","field":"amount","title":"金额","props":{"precision":2}},
             {"type":"input","field":"remark","title":"补充说明","$required":true}]
            """;

    @Autowired
    private ApprovalTemplate approvalTemplate;

    @Autowired
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private Approval approval;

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
    void clearStaleFormState() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id >= 100");
    }

    @Test
    void staleVersionSubmitIsRejectedWithoutWritingAndCurrentVersionCanBeResolved() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("过期表单模板", "staleKey", "版本一审批", V1_FORM_PROPS);
        publish(v1);
        Long templateId = v1.getTemplateId();
        ProcessTemplate v2 = processTemplateService.createRevision(templateId);
        updateUploaded(v2, "staleKey", "版本二审批", V2_FORM_PROPS);
        publish(v2);
        ProcessTemplate v3 = processTemplateService.createRevision(templateId);
        updateUploaded(v3, "staleKey", "版本三审批", V3_FORM_PROPS);
        publish(v3);
        assertEquals(v3.getId(), currentVersionId(templateId));

        SysUser alice = user(2L, "alice", "小艾");
        long before = count("SELECT COUNT(*) FROM oa_process");
        ProcessFormVo staleForm = form(v2.getId(),
                "{\"formData\":{\"reason\":\"出差\",\"days\":2},\"formShowData\":{\"事由\":\"出差\"}}");
        staleForm.setIdempotencyKey("stale-v2-submit");
        BusinessException stale = assertThrows(BusinessException.class,
                () -> approval.startUp(alice, staleForm));
        assertEquals(201, stale.getCode());
        assertEquals("审批模板已更新，请核对新版后重新提交", stale.getMessage());
        assertEquals(before, count("SELECT COUNT(*) FROM oa_process"));

        // HTTP 直接提交旧版本同样 201 且文案一致，不落库。
        String aliceToken = authTokens.token(2L, "alice");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("processTemplateId", v2.getId());
        body.put("processTypeId", 1L);
        body.put("formValues", staleForm.getFormValues());
        body.put("idempotencyKey", "stale-http-submit");
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批模板已更新，请核对新版后重新提交"));
        assertEquals(before, count("SELECT COUNT(*) FROM oa_process"));

        // 伪造新版 id 但只带旧字段（缺新增必填）仍被新版规则拒绝，不能绕过。
        ProcessFormVo forged = form(v3.getId(),
                "{\"formData\":{\"reason\":\"出差\",\"days\":2},\"formShowData\":{}}");
        forged.setIdempotencyKey("forged-v3-submit");
        BusinessException forgedRejected = assertThrows(BusinessException.class,
                () -> approval.startUp(alice, forged));
        assertEquals(201, forgedRejected.getCode());
        assertEquals("补充说明不能为空", forgedRejected.getMessage());
        assertEquals(before, count("SELECT COUNT(*) FROM oa_process"));

        // 可发起清单只列当前生效版本。
        List<Long> startableIds = approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .map(ProcessTemplate::getId)
                .toList();
        assertTrue(startableIds.contains(v3.getId()));
        assertFalse(startableIds.contains(v2.getId()));
        assertFalse(startableIds.contains(v1.getId()));

        // 旧版本链接读取明确标记不可发起并给出更新提示。
        mockMvc.perform(get("/admin/process/getProcessTemplate/" + v2.getId())
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(v2.getId().intValue()))
                .andExpect(jsonPath("$.data.currentVersion").value(false))
                .andExpect(jsonPath("$.data.templateCurrentVersionId").value(v3.getId().intValue()))
                .andExpect(jsonPath("$.data.availableForInitiation").value(false))
                .andExpect(jsonPath("$.data.availabilityMessage").value("审批模板已更新，请核对新版后重新提交"));

        // 只读解析接口按旧版本 id 返回所属模板的当前生效版本与新版表单定义。
        mockMvc.perform(get("/admin/process/getCurrentProcessTemplate/" + v2.getId())
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(v3.getId().intValue()))
                .andExpect(jsonPath("$.data.versionNo").value(3))
                .andExpect(jsonPath("$.data.currentVersion").value(true))
                .andExpect(jsonPath("$.data.availableForInitiation").value(true))
                .andExpect(jsonPath("$.data.formProps").value(V3_FORM_PROPS));
        mockMvc.perform(get("/admin/process/getCurrentProcessTemplate/" + v3.getId())
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(v3.getId().intValue()));
        mockMvc.perform(get("/admin/process/getCurrentProcessTemplate/999999")
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void acceptedRequestReplaysAfterSwitchAndResubmitUsesCurrentVersion() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("A06过期表单模板", "staleA06", "版本一审批", V1_FORM_PROPS);
        publish(v1);
        Long templateId = v1.getTemplateId();
        ProcessTemplate v2 = processTemplateService.createRevision(templateId);
        updateUploaded(v2, "staleA06", "版本二审批", V2_FORM_PROPS);
        publish(v2);
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");

        ProcessFormVo accepted = form(v2.getId(),
                "{\"formData\":{\"reason\":\"出差\",\"days\":2},\"formShowData\":{}}");
        accepted.setIdempotencyKey("accepted-v2-key");
        Approval.StartOutcome first = approval.startUp(alice, accepted);
        Long firstProcessId = first.processId();
        assertEquals(v2.getId(), processTemplateId(firstProcessId));
        String v2DefinitionId = publicationDefinitionId(v2.getId());
        ProcessInstance firstInstance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(first.processInstanceId()).singleResult();
        assertEquals(v2DefinitionId, firstInstance.getProcessDefinitionId());
        Task firstTask = taskService.createTaskQuery()
                .processInstanceId(first.processInstanceId()).singleResult();
        assertEquals("版本二审批", firstTask.getName());

        ProcessTemplate v3 = processTemplateService.createRevision(templateId);
        updateUploaded(v3, "staleA06", "版本三审批", V3_FORM_PROPS);
        publish(v3);
        assertEquals(v3.getId(), currentVersionId(templateId));
        String v3DefinitionId = publicationDefinitionId(v3.getId());
        assertNotEquals(v2DefinitionId, v3DefinitionId);

        // 切版后重试已受理的同一次提交：仍返回原审批，不因版本切换报错、不重复发起。
        long beforeReplay = count("SELECT COUNT(*) FROM oa_process");
        ProcessFormVo replay = form(v2.getId(), accepted.getFormValues());
        replay.setIdempotencyKey("accepted-v2-key");
        Approval.StartOutcome replayed = approval.startUp(alice, replay);
        assertEquals(firstProcessId, replayed.processId());
        assertEquals(beforeReplay, count("SELECT COUNT(*) FROM oa_process"));

        // 在途审批保留原版流程定义与任务名。
        Task inflight = taskService.createTaskQuery()
                .processInstanceId(first.processInstanceId()).singleResult();
        assertEquals("版本二审批", inflight.getName());
        assertEquals(v2DefinitionId, runtimeService.createProcessInstanceQuery()
                .processInstanceId(first.processInstanceId()).singleResult().getProcessDefinitionId());

        // 拒绝后重提属于新申请：旧版本 id 仍拒绝；当前版本 id 发起并绑定 V3。
        ApprovalVo reject = new ApprovalVo();
        reject.setProcessId(firstProcessId);
        reject.setTaskId(inflight.getId());
        reject.setStatus(-1);
        approval.approve(zhangsan, reject);
        assertEquals(-1, processStatus(firstProcessId));

        ProcessFormVo oldResubmit = form(v2.getId(),
                "{\"formData\":{\"reason\":\"出差\",\"days\":2},\"formShowData\":{}}");
        oldResubmit.setIdempotencyKey("resubmit-old-v2");
        BusinessException oldRejected = assertThrows(BusinessException.class,
                () -> approval.startUp(alice, oldResubmit));
        assertEquals(201, oldRejected.getCode());
        assertEquals("审批模板已更新，请核对新版后重新提交", oldRejected.getMessage());

        ProcessFormVo resubmit = form(v3.getId(),
                "{\"formData\":{\"reason\":\"出差\",\"amount\":5000.01,\"remark\":\"新版说明\"},\"formShowData\":{}}");
        resubmit.setIdempotencyKey("resubmit-v3");
        Approval.StartOutcome second = approval.startUp(alice, resubmit);
        assertEquals(v3.getId(), processTemplateId(second.processId()));
        assertEquals(v3DefinitionId, runtimeService.createProcessInstanceQuery()
                .processInstanceId(second.processInstanceId()).singleResult().getProcessDefinitionId());
        assertEquals("版本三审批", taskService.createTaskQuery()
                .processInstanceId(second.processInstanceId()).singleResult().getName());

        // 撤回后重提同样按当前生效版本发起。
        approval.withdraw(alice, second.processId());
        assertEquals(-2, processStatus(second.processId()));
        ProcessFormVo resubmitAfterWithdraw = form(v3.getId(),
                "{\"formData\":{\"reason\":\"出差\",\"amount\":5000.01,\"remark\":\"新版说明\"},\"formShowData\":{}}");
        resubmitAfterWithdraw.setIdempotencyKey("resubmit-v3-withdraw");
        Approval.StartOutcome third = approval.startUp(alice, resubmitAfterWithdraw);
        assertEquals(v3.getId(), processTemplateId(third.processId()));
        assertEquals("版本三审批", taskService.createTaskQuery()
                .processInstanceId(third.processInstanceId()).singleResult().getName());

        // 历史行仍绑定原版本，新申请与重提绑定新版。
        assertEquals(v2.getId(), processTemplateId(firstProcessId));
        assertEquals(v3.getId(), processTemplateId(second.processId()));
        assertEquals(v3.getId(), processTemplateId(third.processId()));
    }

    // ---------------------------------------------------------------- fixtures

    @Test
    void employeeTemplateEndpointsExposeOnlyInitiationFieldsWithoutDraftsOrHistory() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate(
                "发起页最小字段模板", "startFields", "版本一审批", V1_FORM_PROPS);
        publish(v1);
        Long templateId = v1.getTemplateId();
        ProcessTemplate draft = processTemplateService.createRevision(templateId);
        String secretForm = "[{\"type\":\"input\",\"field\":\"secretDraftField\",\"title\":\"草稿机密\"}]";
        String secretDesign = "{\"version\":1,\"nodes\":[{\"id\":\"draft_secret\",\"type\":\"APPROVAL\",\"name\":\"草稿机密节点\"}]}";
        jdbcTemplate.update("UPDATE oa_process_template SET form_props = ?, design_definition = ? WHERE id = ?",
                secretForm, secretDesign, draft.getId());

        String aliceToken = authTokens.token(2L, "alice");
        mockMvc.perform(get("/admin/process/getProcessTemplate/" + v1.getId())
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(v1.getId().intValue()))
                .andExpect(jsonPath("$.data.formProps").value(V1_FORM_PROPS))
                .andExpect(jsonPath("$.data.formOptions").value("{}"))
                .andExpect(jsonPath("$.data.versions").doesNotExist())
                .andExpect(jsonPath("$.data.designDefinition").doesNotExist())
                .andExpect(jsonPath("$.data.approverRules").doesNotExist());
        mockMvc.perform(get("/admin/process/getCurrentProcessTemplate/" + v1.getId())
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(v1.getId().intValue()))
                .andExpect(jsonPath("$.data.versions").doesNotExist())
                .andExpect(jsonPath("$.data.designDefinition").doesNotExist());
        mockMvc.perform(get("/admin/process/getProcessTemplate/" + draft.getId())
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").doesNotExist());
        String employeeBody = mockMvc.perform(get("/admin/process/getProcessTemplate/" + v1.getId())
                        .header("token", aliceToken))
                .andReturn().getResponse().getContentAsString();
        assertFalse(employeeBody.contains("secretDraftField"), employeeBody);
        assertFalse(employeeBody.contains("draft_secret"), employeeBody);

        // 管理端模板详情仍保留完整版本清单（含未发布草稿的表单与设计定义）。
        Long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        String adminToken = authTokens.token(adminId, "admin");
        mockMvc.perform(get("/admin/process/processTemplate/get/" + v1.getId())
                        .header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.versions.length()").value(2))
                .andExpect(jsonPath("$.data.versions[1].formProps").value(secretForm))
                .andExpect(jsonPath("$.data.versions[1].designDefinition").value(secretDesign));
    }

    private ProcessTemplate saveUploadedTemplate(
            String name, String key, String taskName, String formProps) throws IOException {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setIconUrl("icons/upload.png");
        template.setProcessTypeId(1L);
        template.setDescription("过期表单模板说明");
        template.setFormProps(formProps);
        template.setFormOptions("{}");
        template.setProcessSource(ApprovalTemplateSupport.来源_上传);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", key + ".zip", "application/zip", singleTaskZip(key, taskName)));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private void updateUploaded(
            ProcessTemplate version, String key, String taskName, String formProps) throws IOException {
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", key + ".zip", "application/zip", singleTaskZip(key, taskName)));
        ProcessTemplate change = new ProcessTemplate();
        change.setId(version.getId());
        change.setRevision(approvalTemplate.read(version.getId()).getRevision());
        change.setFormProps(formProps);
        change.setProcessDefinitionKey(uploaded.processDefinitionKey());
        change.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(change);
    }

    private void publish(ProcessTemplate template) {
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
    }

    private Long currentVersionId(Long templateId) {
        return jdbcTemplate.queryForObject(
                "SELECT current_version_id FROM oa_process_template_def WHERE id = ?",
                Long.class, templateId);
    }

    private String publicationDefinitionId(Long versionId) {
        return jdbcTemplate.queryForObject(
                "SELECT process_definition_id FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, versionId);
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

    private static ProcessFormVo form(Long templateId, String formValues) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues(formValues);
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
