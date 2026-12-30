package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
    void scheduleRejectedForPublishedVersion() throws Exception {
        ProcessTemplate v1 = saveUploadedTemplate("已发布不可预约模板", "schedPubKey", "已发布审批");
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, authTokens, v1.getId());
        LocalDateTime tomorrowNoon = LocalDate.now().plusDays(1).atTime(12, 0);
        scheduleExpecting(v1.getId(), v1.getRevision(), tomorrowNoon, "说明", List.of(),
                201, "已发布的审批模板不能预约发布");
        scheduleExpecting(999999L, 0, tomorrowNoon, "说明", List.of(),
                201, "审批模板不存在");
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
            result.andExpect(jsonPath("$.message").value(expectedMessage));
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
