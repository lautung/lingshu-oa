package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 真实 PostgreSQL 审批域集成测试的共享夹具（#639 T03）：种子管理员登录、创建审批成员、
 * 通过 HTTP 创建并发布上传流程模板、清理审批运行态与引擎实例/历史。
 *
 * <p>每个测试类使用独立空库，模板只发布一次并跨用例复用（不删除引擎部署），
 * 运行态数据在每个用例前清空。
 */
final class PostgresProcessFixtures {

    static final String PLAIN_PASSWORD = "111111";
    static final String TEMPLATE_NAME = "PG两步审批";

    private PostgresProcessFixtures() {
    }

    static String loginAdmin(MockMvc mockMvc) throws Exception {
        return login(mockMvc, "admin", PLAIN_PASSWORD);
    }

    static String login(MockMvc mockMvc, String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.data.token");
    }

    static long ensureUser(MockMvc mockMvc, JdbcTemplate jdbcTemplate, String adminToken,
                           String username, String name) throws Exception {
        Long existing = jdbcTemplate.query(
                "SELECT id FROM sys_user WHERE username = ? AND is_deleted = 0",
                rs -> rs.next() ? rs.getLong(1) : null, username);
        if (existing != null) {
            return existing;
        }
        MvcResult result = mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + PLAIN_PASSWORD
                                + "\",\"name\":\"" + name + "\",\"status\":1}"))
                .andExpect(status().isOk())
                .andReturn();
        assertSuccessCode(result, "创建用户 " + username);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = ? AND is_deleted = 0", Long.class, username);
    }

    /** 通过 HTTP 保存、上传流程 zip、更新模板绑定并发布两步审批模板；已发布时直接返回已有版本 id。 */
    static long ensurePublishedTwoStepTemplate(MockMvc mockMvc, JdbcTemplate jdbcTemplate,
                                               String adminToken) throws Exception {
        Long existing = jdbcTemplate.query(
                "SELECT t.id FROM oa_process_template t "
                        + "JOIN oa_process_template_publication p ON p.process_template_id = t.id "
                        + "WHERE t.name = ? AND t.status = 1 AND t.is_deleted = 0",
                rs -> rs.next() ? rs.getLong(1) : null, TEMPLATE_NAME);
        if (existing != null) {
            return existing;
        }
        return publishTemplate(mockMvc, jdbcTemplate, adminToken, TEMPLATE_NAME,
                "approvalTwoStep.zip", twoStepZip());
    }

    static long publishTemplate(MockMvc mockMvc, JdbcTemplate jdbcTemplate, String adminToken,
                                String name, String zipFilename, byte[] zipBytes) throws Exception {
        MvcResult saved = mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"processTypeId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        Number savedId = JsonPath.read(saved.getResponse().getContentAsString(), "$.data.id");
        Number savedRevision = JsonPath.read(saved.getResponse().getContentAsString(), "$.data.revision");
        long templateId = savedId.longValue();

        MvcResult uploaded = mockMvc.perform(multipart("/admin/process/processTemplate/uploadProcessDefinition")
                        .file(new MockMultipartFile("file", zipFilename, "application/zip", zipBytes))
                        .header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String uploadedBody = uploaded.getResponse().getContentAsString();
        String processDefinitionKey = JsonPath.read(uploadedBody, "$.data.processDefinitionKey");
        String processDefinitionPath = JsonPath.read(uploadedBody, "$.data.processDefinitionPath");

        MvcResult updated = mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + templateId + ",\"revision\":" + savedRevision.intValue()
                                + ",\"name\":\"" + name + "\",\"processTypeId\":1,"
                                + "\"processDefinitionKey\":\"" + processDefinitionKey + "\","
                                + "\"processDefinitionPath\":\"" + processDefinitionPath + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        assertSuccessCode(updated, "更新模板 " + name);
        Number updatedRevision = JsonPath.read(
                updated.getResponse().getContentAsString(), "$.data.revision");

        MvcResult published = mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":" + updatedRevision.intValue()
                                + ",\"releaseNote\":\"PG 集成测试发布\"}"))
                .andExpect(status().isOk())
                .andReturn();
        assertSuccessCode(published, "发布模板 " + name);
        return templateId;
    }

    static byte[] twoStepZip() throws IOException {
        return classpathZip("process/approval-two-step.bpmn20.xml", "approval-two-step.bpmn20.xml");
    }

    static byte[] classpathZip(String resource, String entryName) throws IOException {
        try (InputStream input = PostgresProcessFixtures.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input, "缺少测试资源 " + resource);
            return zipOf(entryName, input.readAllBytes());
        }
    }

    static byte[] zipOf(String entryName, String bpmnXml) throws IOException {
        return zipOf(entryName, bpmnXml.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] zipOf(String entryName, byte[] content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(entryName));
            zip.write(content);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    static void clearEngineInstances(RuntimeService runtimeService, HistoryService historyService) {
        runtimeService.createProcessInstanceQuery().list()
                .forEach(instance -> runtimeService.deleteProcessInstance(instance.getId(), "pg-it-reset"));
        historyService.createHistoricProcessInstanceQuery().list()
                .forEach(instance -> historyService.deleteHistoricProcessInstance(instance.getId()));
    }

    /** 清空审批运行态账本与引擎实例/历史；保留模板、部署、用户与菜单夹具。 */
    static void clearApprovalState(JdbcTemplate jdbcTemplate,
                                   RuntimeService runtimeService,
                                   HistoryService historyService) {
        clearEngineInstances(runtimeService, historyService);
        jdbcTemplate.update("DELETE FROM oa_process_add_sign_task");
        jdbcTemplate.update("DELETE FROM oa_process_cc");
        jdbcTemplate.update("DELETE FROM oa_process_record");
        jdbcTemplate.update("DELETE FROM oa_process_condition_record");
        jdbcTemplate.update("DELETE FROM oa_process_task_timeout");
        jdbcTemplate.update("DELETE FROM oa_process_exception");
        jdbcTemplate.update("DELETE FROM oa_process");
    }

    static void assertSuccessCode(MvcResult result, String subject) throws Exception {
        String body = result.getResponse().getContentAsString();
        Integer code = JsonPath.read(body, "$.code");
        assertEquals(200, code.intValue(), subject + " 应成功，实际响应: " + body);
    }
}
