package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.demo.DemoApprovalArtifact;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 人事、考勤、报销域在真实 PostgreSQL 上的共享夹具（#639 T04）：发布真实业务审批模板
 * （DEMO BPMN + DEPT_LEADER 审批人规则 + 业务键映射），以及走真实 HTTP 的待办查询、
 * 通过/拒绝、撤回与审批状态清理。
 *
 * <p>模板每个测试类只发布一次（类库独立），运行态数据在每个用例前由
 * {@link #clearApprovalRuntime} 清空并保留引擎部署。
 */
final class PostgresBusinessFixtures {

    private PostgresBusinessFixtures() {
    }

    /**
     * 走真实 HTTP 发布一份业务审批模板并写入 {@code oa_business_template} 映射。
     * BPMN 取自演示流程资源（单节点 task id = {@code deptLeaderReview}，DEPT_LEADER 规则），
     * 与生产演示模板同源；返回版本行 id（{@code oa_process_template.id}）。
     */
    static long publishBusinessTemplate(MockMvc mockMvc, JdbcTemplate jdbcTemplate,
                                        String adminToken, String name, String businessType,
                                        String bpmnResource) throws Exception {
        MvcResult saved = mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"processTypeId\":1,"
                                + "\"purpose\":\"BUSINESS\",\"businessType\":\"" + businessType + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long versionId = ((Number) JsonPath.read(
                saved.getResponse().getContentAsString(), "$.data.id")).longValue();
        int revision = ((Number) JsonPath.read(
                saved.getResponse().getContentAsString(), "$.data.revision")).intValue();
        Long defId = jdbcTemplate.queryForObject(
                "SELECT template_id FROM oa_process_template WHERE id = ?", Long.class, versionId);
        assertNotNull(defId, "版本行缺少模板层 id");

        // DEPT_LEADER 规则：按发起人所在部门的负责人解析审批人。
        jdbcTemplate.update("INSERT INTO oa_process_approver_rule (process_template_id, "
                        + "task_definition_key, source_type, target_id, create_time, update_time, "
                        + "is_deleted) VALUES (?, 'deptLeaderReview', 'DEPT_LEADER', NULL, "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                versionId);

        MvcResult uploaded = mockMvc.perform(multipartUpload(
                        DemoApprovalArtifact.zip(bpmnResource), archiveNameFor(bpmnResource),
                        adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String uploadedBody = uploaded.getResponse().getContentAsString();
        String processDefinitionKey = JsonPath.read(uploadedBody, "$.data.processDefinitionKey");
        String processDefinitionPath = JsonPath.read(uploadedBody, "$.data.processDefinitionPath");

        MvcResult updated = mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + versionId + ",\"revision\":" + revision
                                + ",\"name\":\"" + name + "\",\"processTypeId\":1,"
                                + "\"purpose\":\"BUSINESS\",\"businessType\":\"" + businessType + "\","
                                + "\"processDefinitionKey\":\"" + processDefinitionKey + "\","
                                + "\"processDefinitionPath\":\"" + processDefinitionPath + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        PostgresProcessFixtures.assertSuccessCode(updated, "更新业务模板 " + name);
        int updatedRevision = ((Number) JsonPath.read(
                updated.getResponse().getContentAsString(), "$.data.revision")).intValue();

        MvcResult published = mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":" + updatedRevision + ",\"releaseNote\":\"PG T04 测试发布\"}"))
                .andExpect(status().isOk())
                .andReturn();
        PostgresProcessFixtures.assertSuccessCode(published, "发布业务模板 " + name);

        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = ?", businessType);
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id, "
                        + "create_time, update_time, is_deleted) VALUES (?, ?, CURRENT_TIMESTAMP, "
                        + "CURRENT_TIMESTAMP, 0)",
                businessType, defId);
        return versionId;
    }

    private static org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder
            multipartUpload(byte[] zipBytes, String archiveName, String adminToken) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .multipart("/admin/process/processTemplate/uploadProcessDefinition")
                .file(new MockMultipartFile("file", archiveName, "application/zip", zipBytes))
                .header("token", adminToken);
    }

    /** 上传文件名去掉扩展名即流程定义 key（ProcessDefinitionStorage 的解析口径）。 */
    private static String archiveNameFor(String bpmnResource) {
        return switch (bpmnResource) {
            case "processes/hr-transfer.bpmn20.xml" -> "hrTransfer.zip";
            case "processes/hr-resign.bpmn20.xml" -> "hrResign.zip";
            case "processes/attendance-leave.bpmn20.xml" -> "attendanceLeave.zip";
            case "processes/attendance-overtime.bpmn20.xml" -> "attendanceOvertime.zip";
            case "processes/expense-claim.bpmn20.xml" -> "expenseClaim.zip";
            default -> throw new IllegalArgumentException("未知 BPMN 资源: " + bpmnResource);
        };
    }

    static long latestProcessId(JdbcTemplate jdbcTemplate, String businessType, long businessId) {
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process WHERE business_type = ? AND business_id = ? "
                        + "ORDER BY id DESC LIMIT 1", Long.class, businessType, businessId);
        assertNotNull(id, "审批不存在: " + businessType + "/" + businessId);
        return id;
    }

    static String pendingTaskId(MockMvc mockMvc, String approverToken, long processId)
            throws Exception {
        String body = mockMvc.perform(get("/admin/process/findPending/1/50")
                        .header("token", approverToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> rows = JsonPath.read(body, "$.data.records");
        for (Map<String, Object> row : rows) {
            if (((Number) row.get("id")).longValue() == processId) {
                return String.valueOf(row.get("taskId"));
            }
        }
        throw new AssertionError("审批人待处理中找不到审批 " + processId);
    }

    static ResultActions approve(MockMvc mockMvc, String approverToken, long processId,
                                 String taskId, int status) throws Exception {
        return mockMvc.perform(post("/admin/process/approve")
                .header("token", approverToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"processId\":" + processId + ",\"taskId\":\"" + taskId
                        + "\",\"status\":" + status + "}"));
    }

    static void approveOk(MockMvc mockMvc, String approverToken, long processId, String taskId,
                          int status) throws Exception {
        approve(mockMvc, approverToken, processId, taskId, status)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    static ResultActions withdraw(MockMvc mockMvc, String applicantToken, long processId)
            throws Exception {
        return mockMvc.perform(post("/admin/process/withdraw/" + processId)
                .header("token", applicantToken));
    }

    static void clearApprovalRuntime(JdbcTemplate jdbcTemplate,
                                     RuntimeService runtimeService,
                                     HistoryService historyService) {
        PostgresProcessFixtures.clearApprovalState(jdbcTemplate, runtimeService, historyService);
    }

    static void assertSuccess(MvcResult result, String subject) throws Exception {
        PostgresProcessFixtures.assertSuccessCode(result, subject);
        assertEquals(200, ((Number) JsonPath.read(
                result.getResponse().getContentAsString(), "$.code")).intValue());
    }
}
