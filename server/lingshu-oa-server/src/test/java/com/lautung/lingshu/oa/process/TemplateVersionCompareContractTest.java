package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 任意两个可视化版本结构化差异合同（#606，审批二期 P6b）：
 * 发布人可选择同一模板任意两个可视化版本，只读核对节点、条件阈值（5000 → 10000）、审批人规则、
 * 审批方式、办理时限、自审策略、备用审批人与表单必填项的前后值；比较不修改任何版本、发布记录
 * 或在途审批；接口权限与模板读取一致（页面授予即可）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_version_compare_606;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class TemplateVersionCompareContractTest {

    private static final String PREFIX = "t606";
    private static final long PAGE_USER = 60601L;
    private static final long NO_PAGE_USER = 60602L;
    private static final long ROLE_PAGE_ONLY = 6061L;
    private static final long DEPT = 100L;
    private static final long LEADER = 3L;

    private static final String FORM_V1 = """
            [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
              "props":{"precision":2}}]
            """;
    private static final String FORM_V2 = """
            [{"type":"inputNumber","field":"amount","title":"报销金额","$required":false,
              "props":{"precision":2}},
             {"type":"input","field":"remark","title":"备注"}]
            """;
    private static final String DESIGN_V1 = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"},"selfApproval":{"mode":"DENY"}},
              {"id":"cond_1","type":"CONDITION","name":"金额分流",
               "branches":[
                 {"id":"branch_1","name":"超过 5000 元",
                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                            "approver":{"sourceType":"USER","targetId":3}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
            ]}
            """;
    private static final String DESIGN_V2 = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人复核",
               "approver":{"sourceType":"ROLE","targetId":821},
               "selfApproval":{"mode":"ALLOW"},"approvalMode":"COUNTERSIGN",
               "timeLimitHours":24,"backupApprover":{"sourceType":"USER","targetId":5}},
              {"id":"cond_1","type":"CONDITION","name":"金额分流",
               "branches":[
                 {"id":"branch_1","name":"超过 10000 元",
                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"10000"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                            "approver":{"sourceType":"USER","targetId":5}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
            ]}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private TaskService taskService;

    @BeforeEach
    void setUp() {
        resetFixtures();
        jdbcTemplate.update("UPDATE sys_user SET dept_id = ? WHERE id IN (2, 3, 4, 5)", DEPT);
        jdbcTemplate.update("UPDATE sys_dept SET leader_user_id = ? WHERE id = ?", LEADER, DEPT);
        insertUser(PAGE_USER, "t606-page-only", "t606仅页面用户");
        insertUser(NO_PAGE_USER, "t606-no-page", "t606无页面用户");
    }

    @AfterEach
    void cleanup() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        resetFixtures();
    }

    @Test
    void comparesAnyTwoVisualVersionsWithBeforeAndAfterValuesAndDoesNotTouchVersionsOrInFlight()
            throws Exception {
        long v1 = saveVisual("t606版本对比模板", DESIGN_V1, FORM_V1);
        assertTrue(simulate(v1, 4L, Map.of("amount", "6000")).path("success").asBoolean());
        publish(v1, "t606发布：V1 基线");
        Long templateId = templateOf(v1);
        assertNotNull(templateId);

        // 在途申请：用 V1（5000 元阈值）发起并停在部门负责人审批。
        String lisi = authTokens.token(4L, "lisi");
        long processId = startUpHttp(lisi, v1,
                "{\"formData\":{\"amount\":\"6000\"},\"formShowData\":{\"报销金额\":\"6000\"}}",
                "t606-inflight-1");
        assertEquals(1, processStatus(processId));
        assertEquals(v1, jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE id = ?", Long.class, processId));
        String instanceId = jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?", String.class, processId);
        assertNotNull(instanceId);
        long pendingTasksBefore = taskService.createTaskQuery()
                .processInstanceId(instanceId).count();
        assertTrue(pendingTasksBefore > 0);

        ProcessTemplate v2 = processTemplateService.createRevision(templateId);
        long v2Id = v2.getId();
        updateVisual(v2Id, "t606版本对比模板", DESIGN_V2, FORM_V2);

        List<Map<String, Object>> versionsBefore = versionRows(templateId);
        Map<String, Object> defBefore = templateDefRow(templateId);
        List<Map<String, Object>> publicationsBefore = publicationRows(templateId);
        List<Map<String, Object>> processBefore = processRows(processId);
        long recordsBefore = count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = ?",
                processId);

        JsonNode diff = compare(templateId, v1, v2Id, adminToken());
        assertEquals(200, diff.path("code").asInt(), diff.toString());
        JsonNode data = diff.path("data");
        assertEquals(templateId.longValue(), data.path("templateId").asLong());
        assertEquals(v1, data.path("baselineVersionId").asLong());
        assertEquals(1, data.path("baselineVersionNo").asInt());
        assertEquals(v2Id, data.path("candidateVersionId").asLong());
        assertEquals(2, data.path("candidateVersionNo").asInt());
        assertFalse(data.path("firstPublish").asBoolean());
        assertTrue(data.path("hasChanges").asBoolean());
        assertTrue(data.path("summary").asText().contains("与 V1 相比"), data.toString());

        // 节点增删改名与顺序、条件阈值前后值（5000 → 10000）。
        assertItem(data, "NODE", "RENAMED", "部门负责人审批", "部门负责人复核");
        assertItem(data, "CONDITION", "CHANGED", "报销金额(amount) 大于 5000",
                "报销金额(amount) 大于 10000");
        assertTrue(itemMessages(data).contains("条件阈值变化：条件分支节点[金额分流]分支[超过 10000 元]"
                        + "的字段[报销金额(amount)]判断从「大于 5000」改为「大于 10000」"),
                data.toString());
        assertItem(data, "CONDITION", "RENAMED", "超过 5000 元", "超过 10000 元");
        // 审批人规则来源与目标、审批方式、办理时限、异常策略（自审策略与备用审批人）。
        assertItem(data, "APPROVER", "CHANGED", "部门负责人", "角色（审批角色）");
        assertItem(data, "APPROVER", "CHANGED", "指定人员（张三）", "指定人员（小叶）");
        assertItem(data, "APPROVAL_MODE", "CHANGED", "或签", "会签");
        assertItem(data, "TIME_LIMIT", "CHANGED", "不限时", "24 小时");
        assertItem(data, "SELF_APPROVAL", "CHANGED", "禁止自审", "允许自审");
        assertItem(data, "BACKUP_APPROVER", "CHANGED", "未配置", "指定人员（小叶）");
        // 表单字段与必填项。
        assertTrue(itemMessages(data).contains("表单字段[报销金额(amount)]由必填改为选填"),
                data.toString());
        assertTrue(itemMessages(data).contains("新增表单字段[备注(remark)]（选填）"),
                data.toString());

        // 反向比较展示相反的前后值；同版本对比无业务变化。
        JsonNode reverse = compare(templateId, v2Id, v1, adminToken()).path("data");
        assertItem(reverse, "CONDITION", "CHANGED", "报销金额(amount) 大于 10000",
                "报销金额(amount) 大于 5000");
        assertItem(reverse, "TIME_LIMIT", "CHANGED", "24 小时", "不限时");
        JsonNode same = compare(templateId, v1, v1, adminToken()).path("data");
        assertFalse(same.path("hasChanges").asBoolean());
        assertTrue(same.path("summary").asText().contains("无业务变化"), same.toString());

        // 只读：版本、模板层、发布记录、在途审批、账本与引擎任务均未改变。
        assertEquals(versionsBefore, versionRows(templateId), "对比不得改动任何版本内容");
        assertEquals(defBefore, templateDefRow(templateId), "对比不得改动模板层当前生效版本");
        assertEquals(publicationsBefore, publicationRows(templateId), "对比不得改动发布记录");
        assertEquals(processBefore, processRows(processId), "对比不得改动在途申请");
        assertEquals(recordsBefore,
                count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = ?", processId));
        assertEquals(pendingTasksBefore, taskService.createTaskQuery()
                .processInstanceId(instanceId).count());
        assertEquals(v1, jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE id = ?", Long.class, processId));
        assertEquals(v1, jdbcTemplate.queryForObject(
                "SELECT current_version_id FROM oa_process_template_def WHERE id = ?",
                Long.class, templateId));
    }

    @Test
    void comparePermissionMatchesTemplateReadAndRejectsIncompatibleVersions() throws Exception {
        long v1 = saveVisual("t606权限模板", DESIGN_V1, FORM_V1);
        assertTrue(simulate(v1, 4L, Map.of("amount", "6000")).path("success").asBoolean());
        publish(v1, "t606发布：权限基线");
        Long templateId = templateOf(v1);
        ProcessTemplate v2 = processTemplateService.createRevision(templateId);
        long v2Id = v2.getId();

        // 页面授予即可查看（与模板读取一致）；无页面授予 205。
        grantBackoffice(ROLE_PAGE_ONLY, PAGE_USER, "t606-page-only",
                "/system/processSet/processTemplate", null);
        String pageOnly = authTokens.token(PAGE_USER, "t606-page-only");
        assertEquals(200, compare(templateId, v1, v2Id, pageOnly).path("code").asInt());
        String noPage = authTokens.token(NO_PAGE_USER, "t606-no-page");
        expectCode(get(comparePath(templateId, v1, v2Id)).header("token", noPage), 205);

        // 不同模板的版本、不存在的版本与上传版本分别拒绝。
        long other = saveVisual("t606其他模板", DESIGN_V1, FORM_V1);
        JsonNode crossTemplate = compare(templateId, v1, other, adminToken());
        assertApiError(crossTemplate, 201, "所选版本不属于当前模板");
        JsonNode missing = compare(templateId, v1, 999999L, adminToken());
        assertApiError(missing, 201, "对比版本不存在");
        JsonNode missingBaseline = compare(templateId, 999999L, v1, adminToken());
        assertApiError(missingBaseline, 201, "基线版本不存在");

        long uploadLike = saveVisual("t606上传来源模板", DESIGN_V1, FORM_V1);
        jdbcTemplate.update("UPDATE oa_process_template SET process_source = 'UPLOAD' WHERE id = ?",
                uploadLike);
        Long uploadTemplateId = templateOf(uploadLike);
        JsonNode uploadRejected = compare(uploadTemplateId, uploadLike, uploadLike, adminToken());
        assertApiError(uploadRejected, 201, "仅支持比较可视化版本");
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private JsonNode compare(long templateId, long baselineId, long candidateId, String token)
            throws Exception {
        String response = mockMvc.perform(get(comparePath(templateId, baselineId, candidateId))
                        .header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }

    private static String comparePath(long templateId, long baselineId, long candidateId) {
        return "/admin/process/processTemplate/versionDiff/" + templateId + "/"
                + baselineId + "/" + candidateId;
    }

    private void assertItem(JsonNode data, String category, String changeType,
                            String before, String after) {
        List<JsonNode> matches = new ArrayList<>();
        for (JsonNode item : data.path("items")) {
            if (category.equals(item.path("category").asText())
                    && changeType.equals(item.path("changeType").asText())) {
                matches.add(item);
            }
        }
        for (JsonNode item : matches) {
            if (before.equals(item.path("before").asText())
                    && after.equals(item.path("after").asText())) {
                return;
            }
        }
        throw new AssertionError("缺少差异项 " + category + "/" + changeType + " "
                + before + " -> " + after + "：" + data.path("items"));
    }

    private static List<String> itemMessages(JsonNode data) {
        List<String> messages = new ArrayList<>();
        for (JsonNode item : data.path("items")) {
            messages.add(item.path("message").asText());
        }
        return messages;
    }

    private long saveVisual(String name, String design, String formProps) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(result -> assertEquals(200,
                        objectMapper.readTree(result.getResponse().getContentAsString())
                                .path("code").asInt()));
        return jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
    }

    private void updateVisual(long versionId, String name, String design, String formProps)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", versionId);
        body.put("revision", revisionOf(versionId));
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(result -> assertEquals(200,
                        objectMapper.readTree(result.getResponse().getContentAsString())
                                .path("code").asInt()));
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
        JsonNode root = objectMapper.readTree(response);
        assertEquals(200, root.path("code").asInt(), response);
        return root.path("data");
    }

    private void publish(long versionId, String releaseNote) throws Exception {
        String checkBody = mockMvc.perform(get(
                                "/admin/process/processTemplate/publishCheck/" + versionId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode check = objectMapper.readTree(checkBody).path("data");
        List<String> warnings = new ArrayList<>();
        for (JsonNode warning : check.path("warnings")) {
            String code = warning.path("code").asText("");
            if (!code.isEmpty()) {
                warnings.add(code);
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("revision", revisionOf(versionId));
        body.put("releaseNote", releaseNote);
        if (!warnings.isEmpty()) {
            body.put("confirmedWarnings", warnings);
        }
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(result -> assertEquals(200,
                        objectMapper.readTree(result.getResponse().getContentAsString())
                                .path("code").asInt()));
    }

    private long startUpHttp(String token, long versionId, String formValues,
                             String idempotencyKey) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("processTemplateId", versionId);
        body.put("processTypeId", 1);
        body.put("formValues", formValues);
        body.put("idempotencyKey", idempotencyKey);
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(result -> assertEquals(200,
                        objectMapper.readTree(result.getResponse().getContentAsString())
                                .path("code").asInt()));
        return jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process WHERE process_template_id = ?",
                Long.class, versionId);
    }

    private void expectCode(RequestBuilder request, int code) throws Exception {
        String response = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals(code, objectMapper.readTree(response).path("code").asInt(), response);
    }

    private void assertApiError(JsonNode envelope, int code, String message) {
        assertEquals(code, envelope.path("code").asInt(), envelope.toString());
        assertEquals(message, envelope.path("message").asText(), envelope.toString());
    }

    private List<Map<String, Object>> versionRows(Long templateId) {
        return jdbcTemplate.queryForList(
                "SELECT id, name, status, revision, version_no, template_id, process_source, "
                        + "CAST(design_definition AS VARCHAR) AS design_definition, "
                        + "CAST(form_props AS VARCHAR) AS form_props "
                        + "FROM oa_process_template WHERE template_id = ? ORDER BY id",
                templateId);
    }

    private Map<String, Object> templateDefRow(Long templateId) {
        return jdbcTemplate.queryForMap(
                "SELECT id, name, purpose, business_type, enabled, current_version_id "
                        + "FROM oa_process_template_def WHERE id = ?", templateId);
    }

    private List<Map<String, Object>> publicationRows(Long templateId) {
        return jdbcTemplate.queryForList(
                "SELECT process_template_id, artifact_path, artifact_sha256, "
                        + "process_definition_key, deployment_id, process_definition_id, "
                        + "published_by, CAST(confirmed_warnings AS VARCHAR) AS confirmed_warnings, "
                        + "simulation_id, content_fingerprint, release_note, create_time, update_time "
                        + "FROM oa_process_template_publication WHERE process_template_id IN "
                        + "(SELECT id FROM oa_process_template WHERE template_id = ?)",
                templateId);
    }

    private List<Map<String, Object>> processRows(long processId) {
        return jdbcTemplate.queryForList(
                "SELECT id, user_id, process_template_id, title, status, process_instance_id, "
                        + "current_auditor, CAST(form_values AS VARCHAR) AS form_values, "
                        + "CAST(condition_snapshot AS VARCHAR) AS condition_snapshot, update_time "
                        + "FROM oa_process WHERE id = ?", processId);
    }

    private int processStatus(long processId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        return status == null ? -1 : status;
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    private Long templateOf(long versionId) {
        return jdbcTemplate.queryForObject(
                "SELECT template_id FROM oa_process_template WHERE id = ?", Long.class, versionId);
    }

    private int revisionOf(long versionId) {
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, versionId);
        return revision == null ? 0 : revision;
    }

    private String adminToken() {
        Long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(adminId, "admin");
    }

    private void insertUser(long id, String username, String name) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, dept_id, "
                + "is_deleted) VALUES (?, ?, '', ?, 1, ?, 0)", id, username, name, DEPT);
    }

    private void grantBackoffice(long roleId, long userId, String username,
                                 String pagePath, String permission) {
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, ?, ?, 1, 0)", roleId, username, username.replace('-', '_'));
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, ?, 0)",
                roleId, userId);
        grantMenu(roleId, pagePath);
        if (permission != null) {
            grantMenu(roleId, permission);
        }
    }

    private void grantMenu(long roleId, String pagePathOrPerm) {
        Integer menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE (path = ? OR perms = ?) AND is_deleted = 0 "
                        + "ORDER BY id LIMIT 1",
                Integer.class, pagePathOrPerm, pagePathOrPerm);
        assertNotNull(menuId, "缺少菜单/按钮种子: " + pagePathOrPerm);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                roleId, menuId);
    }

    private void resetFixtures() {
        jdbcTemplate.update("DELETE FROM oa_process_task_timeout WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't606%'))");
        jdbcTemplate.update("DELETE FROM oa_process_exception WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't606%')");
        jdbcTemplate.update("DELETE FROM oa_process_add_sign_task WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't606%'))");
        jdbcTemplate.update("DELETE FROM oa_process_cc WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't606%'))");
        jdbcTemplate.update("DELETE FROM oa_process_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't606%'))");
        jdbcTemplate.update("DELETE FROM oa_process_condition_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't606%'))");
        jdbcTemplate.update("DELETE FROM oa_attachment WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't606%'))");
        jdbcTemplate.update("DELETE FROM oa_process WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't606%')");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't606%')");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't606%')");
        jdbcTemplate.update("DELETE FROM oa_process_template_simulation WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't606%')");
        jdbcTemplate.update("DELETE FROM oa_process_template_simulation_scenario WHERE template_id IN "
                + "(SELECT id FROM oa_process_template_def WHERE name LIKE 't606%') "
                + "OR process_template_id IN (SELECT id FROM oa_process_template WHERE name LIKE 't606%')");
        jdbcTemplate.update("DELETE FROM oa_process_template_publish_schedule WHERE template_id IN "
                + "(SELECT id FROM oa_process_template_def WHERE name LIKE 't606%')");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE name LIKE 't606%'");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE name LIKE 't606%'");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 6061 AND 6099");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id BETWEEN 60601 AND 60999");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id BETWEEN 60601 AND 60999");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 6061 AND 6099");
    }
}
