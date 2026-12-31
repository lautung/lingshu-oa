package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批模拟场景与批量重跑合同（#605，审批二期 P6a）：
 * <ul>
 *   <li>授权模拟人员保存手填测试输入与模拟申请人，列表与删除沿用模拟权限与数据范围；</li>
 *   <li>用 3 天/4 天请假场景验证阈值修改前后路径差异，批量重跑复用真实条件判断与审批人解析；</li>
 *   <li>发布检查仍绑定当前已保存内容的同版成功模拟，旧场景/旧模拟结果不能用于新版发布；</li>
 *   <li>场景保存与重跑不产生真实任务、通知或业务回写。</li>
 * </ul>
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_simulation_scenario_605;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class TemplateSimulationScenarioContractTest {

    private static final String PREFIX = "t605";

    private static final long DEPT_A = 6050L;
    private static final long DEPT_B = 6051L;
    private static final long APPLICANT_A = 60501L;
    private static final long APPLICANT_B = 60502L;
    private static final long APPROVER_A = 60503L;
    private static final long APPROVER_B = 60504L;
    private static final long SCOPED_USER = 60505L;
    private static final long PAGE_ONLY_USER = 60506L;
    private static final long SIM_ONLY_USER = 60507L;
    private static final long ROLE_SCOPE = 6051L;
    private static final long ROLE_PAGE_ONLY = 6052L;
    private static final long ROLE_SIM_ONLY = 6053L;
    private static final long LEAVE_TYPE_ID = 60501L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private TaskService taskService;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        insertDept(DEPT_A, "t605甲部门");
        insertDept(DEPT_B, "t605乙部门");
        insertUser(APPLICANT_A, "t605-applicant-a", "t605申请人甲", DEPT_A);
        insertUser(APPLICANT_B, "t605-applicant-b", "t605申请人乙", DEPT_B);
        insertUser(APPROVER_A, "t605-approver-a", "t605审批人甲", DEPT_A);
        insertUser(APPROVER_B, "t605-approver-b", "t605审批人乙", DEPT_B);
        insertUser(SCOPED_USER, "t605-scoped", "t605范围模拟员", DEPT_A);
        insertUser(PAGE_ONLY_USER, "t605-page-only", "t605仅页面用户", DEPT_A);
        insertUser(SIM_ONLY_USER, "t605-sim-only", "t605仅模拟用户", DEPT_A);
        jdbcTemplate.update("INSERT INTO attendance_leave_type (id, name, balance_required, "
                        + "overtime_credit, status, sort_no, remark, create_time, update_time, is_deleted) "
                        + "VALUES (?, 't605年假', 0, 0, 1, 1, '', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                LEAVE_TYPE_ID);
    }

    @AfterEach
    void cleanup() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        resetFixtures();
    }

    @Test
    void savesListsAndDeletesScenariosUnderSimulatePermission() throws Exception {
        long versionId = saveVisual("t605请假模拟场景", leaveDesign("3"));
        String admin = adminToken();

        JsonNode saved = saveScenario(versionId, "3天请假", APPLICANT_A,
                Map.of("leaveDays", "3"), admin);
        assertNotNull(saved.path("id").asLong());
        assertEquals("3天请假", saved.path("name").asText());
        assertEquals(APPLICANT_A, saved.path("applicantId").asLong());
        assertEquals("t605申请人甲", saved.path("applicantName").asText());
        assertEquals("3", saved.path("testData").path("leaveDays").asText());
        assertTrue(saved.path("lastSuccess").asBoolean());
        assertEquals(64, saved.path("lastContentFingerprint").asText().length());
        assertTrue(saved.path("lastSimulationId").asLong() > 0);

        JsonNode list = listScenarios(versionId, admin).path("data");
        assertEquals(1, list.size());
        assertEquals("3天请假", list.get(0).path("name").asText());
        assertEquals("3", list.get(0).path("testData").path("leaveDays").asText());

        long scenarioId = saved.path("id").asLong();
        expectCode(delete("/admin/process/processTemplate/simulate/scenarios/" + scenarioId)
                .header("token", admin), 200);
        assertEquals(0, listScenarios(versionId, admin).path("data").size());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_template_simulation_scenario "
                + "WHERE id = ? AND is_deleted = 0", scenarioId));
        JsonNode missing = deleteScenario(scenarioId, admin);
        assertApiError(missing, 201, "模拟场景不存在");

        // 仅页面权限不能保存、列出、批量重跑或删除场景（沿用模拟按钮点授权）。
        grantBackoffice(ROLE_PAGE_ONLY, PAGE_ONLY_USER, "t605-page-only",
                "/system/processSet/processTemplate", null);
        String pageOnly = authTokens.token(PAGE_ONLY_USER, "t605-page-only");
        expectCode(get("/admin/process/processTemplate/simulate/" + versionId + "/scenarios")
                .header("token", pageOnly), 205);
        expectCode(post("/admin/process/processTemplate/simulate/" + versionId + "/scenarios")
                .header("token", pageOnly)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        scenarioBody("越权场景", APPLICANT_A, Map.of("leaveDays", "3")))), 205);
        expectCode(post("/admin/process/processTemplate/simulate/" + versionId + "/scenarios/rerun")
                .header("token", pageOnly), 205);
        expectCode(delete("/admin/process/processTemplate/simulate/scenarios/1")
                .header("token", pageOnly), 205);

        // 仅模拟权限可保存与列出，但不能修改流程设计。
        grantBackoffice(ROLE_SIM_ONLY, SIM_ONLY_USER, "t605-sim-only",
                "/system/processSet/processTemplate", "process:template:simulate");
        String simOnly = authTokens.token(SIM_ONLY_USER, "t605-sim-only");
        JsonNode allowed = saveScenario(versionId, "仅模拟保存", APPLICANT_A,
                Map.of("leaveDays", "4"), simOnly);
        assertEquals("仅模拟保存", allowed.path("name").asText());
        expectCode(get("/admin/process/processTemplate/simulate/" + versionId + "/scenarios")
                .header("token", simOnly), 200);
        expectCode(put("/admin/process/processTemplate/update")
                .header("token", simOnly)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(updateBody(versionId, leaveDesign("4")))), 205);
    }

    @Test
    void scenariosRespectOperatorDataScopeForApplicantAndRerun() throws Exception {
        long versionId = saveVisual("t605范围模拟场景", leaveDesign("3"));
        String admin = adminToken();
        saveScenario(versionId, "范围内申请人", APPLICANT_A, Map.of("leaveDays", "3"), admin);
        saveScenario(versionId, "范围内四天", APPLICANT_A, Map.of("leaveDays", "4"), admin);
        JsonNode outOfScopeScenario = saveScenario(versionId, "范围外申请人", APPLICANT_B,
                Map.of("leaveDays", "4"), admin);
        long outOfScopeId = outOfScopeScenario.path("id").asLong();
        long outOfScopeRunId = outOfScopeScenario.path("lastSimulationId").asLong();

        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, 't605范围角色', 't605_scope_role', 3, 0)", ROLE_SCOPE);
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, ?, 0)",
                ROLE_SCOPE, SCOPED_USER);
        grantMenu(ROLE_SCOPE, "/system/processSet/processTemplate");
        grantMenu(ROLE_SCOPE, "process:template:simulate");
        String scoped = authTokens.token(SCOPED_USER, "t605-scoped");

        // 保存：范围外申请人拒绝，范围内允许。
        JsonNode outOfScope = saveScenarioRaw(versionId, "越权申请人", APPLICANT_B,
                Map.of("leaveDays", "4"), scoped);
        assertApiError(outOfScope, 201, "无权选择该申请人");
        JsonNode inScope = saveScenarioRaw(versionId, "范围内申请", APPLICANT_A,
                Map.of("leaveDays", "3"), scoped);
        assertEquals(200, inScope.path("code").asInt());

        // 列表只返回当前操作者数据范围内的场景（丁部门申请人场景不可见）。
        JsonNode list = listScenarios(versionId, scoped).path("data");
        List<String> names = new ArrayList<>();
        for (JsonNode row : list) {
            names.add(row.path("name").asText());
        }
        assertTrue(names.contains("范围内申请人"), names.toString());
        assertTrue(names.contains("范围内申请"), names.toString());
        assertFalse(names.contains("范围外申请人"), names.toString());

        // 批量重跑：范围外场景记为该场景失败且不更新基准、不泄漏申请人姓名；
        // 范围内场景按当前操作者范围运行，旧基准里部门外审批人姓名被裁剪，不进入差异展示。
        JsonNode rerun = rerunScenarios(versionId, scoped).path("data");
        assertEquals(versionId, rerun.path("templateVersionId").asLong());
        JsonNode blocked = itemByName(rerun, "范围外申请人");
        assertFalse(blocked.path("success").asBoolean());
        assertEquals("无权选择该申请人", blocked.path("error").asText());
        assertTrue(blocked.path("applicantName").isMissingNode()
                || blocked.path("applicantName").isNull());
        long storedRunId = jdbcTemplate.queryForObject(
                "SELECT last_simulation_id FROM oa_process_template_simulation_scenario WHERE id = ?",
                Long.class, outOfScopeId);
        assertEquals(outOfScopeRunId, storedRunId);
        JsonNode allowed = itemByName(rerun, "范围内四天");
        assertTrue(allowed.path("success").asBoolean(), allowed.toString());
        assertFalse(allowed.path("changed").asBoolean());
        String rerunText = rerun.toString();
        assertFalse(rerunText.contains("t605审批人乙"), rerunText);
        assertFalse(rerunText.contains("t605申请人乙"), rerunText);

        // 评审 OCR2 S8：受限保存者的基准已按保存者范围脱敏；宽范围管理员重跑时不得把
        // 「保存者范围内不可见」误报为 APPROVER_CHANGED，且不泄漏旧基准里的范围外身份。
        JsonNode scopedSaved = saveScenario(versionId, "受限保存四天", APPLICANT_A,
                Map.of("leaveDays", "4"), scoped);
        assertNotNull(scopedSaved.path("id").asLong());
        JsonNode adminRerun = rerunScenarios(versionId, admin).path("data");
        JsonNode scopedSavedItem = itemByName(adminRerun, "受限保存四天");
        assertTrue(scopedSavedItem.path("success").asBoolean(), scopedSavedItem.toString());
        assertFalse(scopedSavedItem.path("changed").asBoolean(), scopedSavedItem.toString());
        assertFalse(changeTypes(scopedSavedItem.path("diff")).contains("APPROVER_CHANGED"),
                scopedSavedItem.toString());
        JsonNode previouslyScopedItem = itemByName(adminRerun, "范围内四天");
        assertFalse(previouslyScopedItem.path("changed").asBoolean(), previouslyScopedItem.toString());
    }

    @Test
    void threeAndFourDayLeaveScenariosShowThresholdDiffAndBindPublishCheckToSameContent() throws Exception {
        long versionId = saveVisual("t605请假阈值场景", leaveDesign("3"));
        String admin = adminToken();
        JsonNode saved3 = saveScenario(versionId, "3天请假", APPLICANT_A,
                Map.of("leaveDays", "3"), admin);
        JsonNode saved4 = saveScenario(versionId, "4天请假", APPLICANT_A,
                Map.of("leaveDays", "4"), admin);
        long scenario3Id = saved3.path("id").asLong();
        long scenario4Id = saved4.path("id").asLong();
        long baseline3Id = saved3.path("lastSimulationId").asLong();
        long baseline4Id = saved4.path("lastSimulationId").asLong();
        String oldFingerprint = saved3.path("lastContentFingerprint").asText();
        assertEquals(oldFingerprint, saved4.path("lastContentFingerprint").asText());
        assertEquals(64, oldFingerprint.length());

        // 基准路径：3 天走默认分支，4 天命中加审分支。
        assertEquals(List.of("node_1", "cond_1"), nodeIds(storedResult(scenario3Id)));
        assertEquals("cond_1_default", selectedBranch(storedResult(scenario3Id)));
        JsonNode baseline4 = storedResult(scenario4Id);
        assertEquals(List.of("node_1", "cond_1", "node_2"), nodeIds(baseline4));
        assertEquals("branch_long", selectedBranch(baseline4));

        long processesBefore = count("SELECT COUNT(*) FROM oa_process");
        long recordsBefore = count("SELECT COUNT(*) FROM oa_process_record");
        long noticesBefore = count("SELECT COUNT(*) FROM oa_notice");
        long leavesBefore = count("SELECT COUNT(*) FROM attendance_leave");
        long tasksBefore = taskService.createTaskQuery().count();

        // 调整阈值：超过 3 天 → 超过 4 天。
        updateDesign(versionId, leaveDesign("4"));

        // 旧版本内容下的模拟/场景结果不能用于发布当前内容。
        JsonNode checkBefore = publishCheck(versionId, admin).path("data");
        String newFingerprint = checkBefore.path("contentFingerprint").asText();
        assertTrue(newFingerprint.length() == 64);
        assertFalse(newFingerprint.equals(oldFingerprint));
        assertFalse(checkBefore.path("simulationValid").asBoolean());
        assertTrue(blockingCodes(checkBefore).contains("SIMULATION_MISSING"),
                checkBefore.path("blocking").toString());

        JsonNode rerun = rerunScenarios(versionId, admin).path("data");
        assertEquals(versionId, rerun.path("templateVersionId").asLong());
        assertEquals(newFingerprint, rerun.path("contentFingerprint").asText());
        assertEquals(2, rerun.path("total").asInt());
        assertEquals(1, rerun.path("changed").asInt());
        assertEquals(0, rerun.path("failed").asInt());

        JsonNode item3 = itemByName(rerun, "3天请假");
        assertFalse(item3.path("changed").asBoolean());
        assertTrue(item3.path("result").path("success").asBoolean());
        assertEquals("路径无变化", item3.path("diff").path("summary").asText());
        assertTrue(item3.path("diff").path("hasBaseline").asBoolean());
        assertFalse(item3.path("diff").path("changed").asBoolean());
        assertTrue(item3.path("contentFingerprintChanged").asBoolean());
        assertEquals(oldFingerprint, item3.path("previousContentFingerprint").asText());
        assertEquals(newFingerprint, item3.path("contentFingerprint").asText());
        assertEquals(List.of("node_1", "cond_1"), nodeIds(item3.path("result")));
        assertEquals("cond_1_default", selectedBranch(item3.path("result")));

        JsonNode item4 = itemByName(rerun, "4天请假");
        assertTrue(item4.path("changed").asBoolean());
        assertTrue(item4.path("diff").path("hasBaseline").asBoolean());
        assertTrue(item4.path("diff").path("changed").asBoolean());
        assertTrue(item4.path("diff").path("summary").asText().contains("路径发生变化"));
        assertTrue(changeTypes(item4.path("diff")).contains("BRANCH_CHANGED"));
        assertTrue(changeTypes(item4.path("diff")).contains("REMOVED_NODE"));
        assertTrue(changeMessages(item4.path("diff")).stream()
                        .anyMatch(message -> message.contains("命中分支由[超过 3 天加审]变为[默认分支]")),
                changeMessages(item4.path("diff")).toString());
        assertTrue(changeMessages(item4.path("diff")).stream()
                        .anyMatch(message -> message.contains("移除节点[长假加审]")),
                changeMessages(item4.path("diff")).toString());
        assertEquals(List.of("node_1", "cond_1"), nodeIds(item4.path("result")));
        assertEquals("cond_1_default", selectedBranch(item4.path("result")));
        assertEquals(newFingerprint, item4.path("contentFingerprint").asText());
        long run4Id = item4.path("runId").asLong();
        assertTrue(run4Id > baseline4Id);
        assertEquals(oldFingerprint, item4.path("previousContentFingerprint").asText());

        // 重跑后场景基准更新为当前内容，旧模拟记录仍保留旧指纹。
        JsonNode scenarios = listScenarios(versionId, admin).path("data");
        assertEquals(2, scenarios.size());
        for (JsonNode scenario : scenarios) {
            assertEquals(newFingerprint, scenario.path("lastContentFingerprint").asText());
            assertTrue(scenario.path("lastSuccess").asBoolean());
            assertTrue(scenario.path("lastSimulationId").asLong() > baseline4Id);
        }

        // 同版成功模拟已存在：发布检查恢复有效，且依据是本版新运行而非旧基准。
        JsonNode checkAfter = publishCheck(versionId, admin).path("data");
        assertTrue(checkAfter.path("simulationValid").asBoolean());
        assertTrue(blockingCodes(checkAfter).isEmpty(), checkAfter.path("blocking").toString());
        long simulationId = checkAfter.path("simulationId").asLong();
        assertTrue(simulationId > baseline4Id);
        assertTrue(simulationId != baseline3Id && simulationId != baseline4Id);

        // 只读模拟场景全程不产生真实审批、任务、通知或业务单据回写。
        assertEquals(processesBefore, count("SELECT COUNT(*) FROM oa_process"));
        assertEquals(recordsBefore, count("SELECT COUNT(*) FROM oa_process_record"));
        assertEquals(noticesBefore, count("SELECT COUNT(*) FROM oa_notice"));
        assertEquals(leavesBefore, count("SELECT COUNT(*) FROM attendance_leave"));
        assertEquals(tasksBefore, taskService.createTaskQuery().count());
        assertEquals(2L, count("SELECT COUNT(*) FROM oa_process_template_simulation_scenario "
                + "WHERE id IN (?, ?) AND is_deleted = 0", scenario3Id, scenario4Id));
    }

    @Test
    void requestLevelTestDataErrorsRejectScenarioAndRerunKeepsBaseline() throws Exception {
        long versionId = saveVisual("t605请求级错误场景", leaveDesign("3"));
        String admin = adminToken();

        // 保存：测试字段不在目录 → 201 拒绝，场景与模拟记录都不落库。
        long scenariosBefore = count("SELECT COUNT(*) FROM oa_process_template_simulation_scenario "
                + "WHERE process_template_id = ?", versionId);
        long simulationsBefore = count("SELECT COUNT(*) FROM oa_process_template_simulation "
                + "WHERE process_template_id = ?", versionId);
        JsonNode rejected = saveScenarioRaw(versionId, "非法字段场景", APPLICANT_A,
                Map.of("ghostField", "1"), admin);
        assertEquals(201, rejected.path("code").asInt(), rejected.toString());
        assertTrue(rejected.path("message").asText().contains("ghostField"), rejected.toString());
        assertEquals(scenariosBefore, count("SELECT COUNT(*) FROM oa_process_template_simulation_scenario "
                + "WHERE process_template_id = ?", versionId));
        assertEquals(simulationsBefore, count("SELECT COUNT(*) FROM oa_process_template_simulation "
                + "WHERE process_template_id = ?", versionId));

        // 批量重跑：历史场景测试字段失效只记该项失败，不覆盖原有成功基准。
        JsonNode saved = saveScenario(versionId, "有效基准", APPLICANT_A,
                Map.of("leaveDays", "3"), admin);
        long scenarioId = saved.path("id").asLong();
        long baselineRunId = saved.path("lastSimulationId").asLong();
        String baselineResult = jdbcTemplate.queryForObject(
                "SELECT last_result FROM oa_process_template_simulation_scenario WHERE id = ?",
                String.class, scenarioId);
        jdbcTemplate.update("UPDATE oa_process_template_simulation_scenario SET test_data = ? WHERE id = ?",
                "{\"ghostField\":\"1\"}", scenarioId);

        JsonNode rerun = rerunScenarios(versionId, admin).path("data");
        assertEquals(1, rerun.path("total").asInt());
        assertEquals(1, rerun.path("failed").asInt());
        JsonNode item = itemByName(rerun, "有效基准");
        assertFalse(item.path("success").asBoolean());
        assertTrue(item.path("error").asText().contains("ghostField"), item.toString());
        assertEquals(baselineRunId, jdbcTemplate.queryForObject(
                "SELECT last_simulation_id FROM oa_process_template_simulation_scenario WHERE id = ?",
                Long.class, scenarioId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT last_success FROM oa_process_template_simulation_scenario WHERE id = ?",
                Integer.class, scenarioId));
        assertEquals(baselineResult, jdbcTemplate.queryForObject(
                "SELECT last_result FROM oa_process_template_simulation_scenario WHERE id = ?",
                String.class, scenarioId));

        // 直接模拟保持既有契约：请求级错误返回 success=false 并落一条失败模拟记录。
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", APPLICANT_A);
        body.put("testData", Map.of("ghostField", "1"));
        JsonNode direct = objectMapper.readTree(mockMvc.perform(
                        post("/admin/process/processTemplate/simulate/" + versionId)
                                .header("token", admin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString()).path("data");
        assertFalse(direct.path("success").asBoolean(), direct.toString());
        assertTrue(direct.path("error").asText().contains("ghostField"), direct.toString());
    }

    @Test
    void scenariosFollowTemplateAcrossVersionsAndOldResultsDoNotPublishNewVersion() throws Exception {
        long version1Id = saveVisual("t605跨版本场景", leaveDesign("3"));
        String admin = adminToken();
        saveScenario(version1Id, "3天请假", APPLICANT_A, Map.of("leaveDays", "3"), admin);
        JsonNode saved4 = saveScenario(version1Id, "4天请假", APPLICANT_A,
                Map.of("leaveDays", "4"), admin);
        long baseline4Id = saved4.path("lastSimulationId").asLong();
        String oldFingerprint = saved4.path("lastContentFingerprint").asText();

        // 发布 v1（先确认发布检查列出的全部风险警告）。
        JsonNode check1 = publishCheck(version1Id, admin).path("data");
        assertTrue(check1.path("simulationValid").asBoolean());
        publish(version1Id, admin);

        long templateId = jdbcTemplate.queryForObject(
                "SELECT template_id FROM oa_process_template WHERE id = ?", Long.class, version1Id);
        JsonNode revision = objectMapper.readTree(mockMvc.perform(
                        post("/admin/process/processTemplate/template/" + templateId + "/revision")
                                .header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString());
        long version2Id = revision.path("data").path("id").asLong();
        assertTrue(version2Id > 0 && version2Id != version1Id);

        // 场景按模板层归属：新版本能看到旧版本保存的场景。
        assertEquals(2, listScenarios(version2Id, admin).path("data").size());

        updateDesign(version2Id, leaveDesign("4"));
        JsonNode check2Before = publishCheck(version2Id, admin).path("data");
        String newFingerprint = check2Before.path("contentFingerprint").asText();
        assertFalse(newFingerprint.equals(oldFingerprint));
        assertFalse(check2Before.path("simulationValid").asBoolean());
        assertTrue(blockingCodes(check2Before).contains("SIMULATION_MISSING"),
                check2Before.path("blocking").toString());

        JsonNode rerun = rerunScenarios(version2Id, admin).path("data");
        assertEquals(version2Id, rerun.path("templateVersionId").asLong());
        assertEquals(1, rerun.path("changed").asInt());
        assertEquals(0, rerun.path("failed").asInt());
        JsonNode item4 = itemByName(rerun, "4天请假");
        assertTrue(item4.path("changed").asBoolean());
        assertTrue(changeTypes(item4.path("diff")).contains("REMOVED_NODE"));
        long newRunId = item4.path("runId").asLong();
        assertTrue(newRunId != baseline4Id && newRunId > baseline4Id);
        assertEquals(version2Id, jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process_template_simulation WHERE id = ?",
                Long.class, newRunId));

        JsonNode check2After = publishCheck(version2Id, admin).path("data");
        assertTrue(check2After.path("simulationValid").asBoolean());
        assertTrue(blockingCodes(check2After).isEmpty(), check2After.path("blocking").toString());
        long simulationId = check2After.path("simulationId").asLong();
        assertTrue(simulationId != baseline4Id && simulationId > baseline4Id);
        assertEquals(version2Id, jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process_template_simulation WHERE id = ?",
                Long.class, simulationId));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static String leaveDesign(String threshold) {
        return """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"USER","targetId":60503}},
                  {"id":"cond_1","type":"CONDITION","name":"请假天数分流",
                   "branches":[
                     {"id":"branch_long","name":"超过 %s 天加审",
                      "groups":[{"conditions":[{"field":"leaveDays","operator":"GT","value":"%s"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"长假加审",
                                "approver":{"sourceType":"USER","targetId":60504}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """.formatted(threshold, threshold);
    }

    private long saveVisual(String name, String design) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", "[]");
        body.put("formOptions", "{}");
        body.put("purpose", "BUSINESS");
        body.put("businessType", "attendance.leave");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process_template WHERE name = ? ORDER BY id DESC LIMIT 1",
                Long.class, name);
        assertNotNull(id);
        return id;
    }

    private Map<String, Object> updateBody(long versionId, String design) {
        String name = jdbcTemplate.queryForObject(
                "SELECT name FROM oa_process_template WHERE id = ?", String.class, versionId);
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, versionId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", versionId);
        body.put("revision", revision == null ? 0 : revision);
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", "[]");
        body.put("formOptions", "{}");
        return body;
    }

    private void updateDesign(long versionId, String design) throws Exception {
        expectCode(put("/admin/process/processTemplate/update")
                .header("token", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(updateBody(versionId, design))), 200);
    }

    private Map<String, Object> scenarioBody(String name, long applicantId,
                                             Map<String, Object> testData) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("applicantId", applicantId);
        body.put("testData", testData);
        return body;
    }

    private JsonNode saveScenario(long versionId, String name, long applicantId,
                                  Map<String, Object> testData, String token) throws Exception {
        JsonNode response = saveScenarioRaw(versionId, name, applicantId, testData, token);
        assertEquals(200, response.path("code").asInt(), response.toString());
        return response.path("data");
    }

    private JsonNode saveScenarioRaw(long versionId, String name, long applicantId,
                                     Map<String, Object> testData, String token) throws Exception {
        String body = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId
                        + "/scenarios")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                scenarioBody(name, applicantId, testData))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private JsonNode listScenarios(long versionId, String token) throws Exception {
        String body = mockMvc.perform(get("/admin/process/processTemplate/simulate/" + versionId
                        + "/scenarios")
                        .header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private JsonNode deleteScenario(long scenarioId, String token) throws Exception {
        String body = mockMvc.perform(delete("/admin/process/processTemplate/simulate/scenarios/"
                        + scenarioId)
                        .header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private JsonNode rerunScenarios(long versionId, String token) throws Exception {
        String body = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId
                        + "/scenarios/rerun")
                        .header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private JsonNode publishCheck(long versionId, String token) throws Exception {
        String body = mockMvc.perform(get("/admin/process/processTemplate/publishCheck/" + versionId)
                        .header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private void publish(long versionId, String token) throws Exception {
        JsonNode check = publishCheck(versionId, token).path("data");
        List<String> warnings = new ArrayList<>();
        for (JsonNode warning : check.path("warnings")) {
            String code = warning.path("code").asText("");
            if (!code.isEmpty()) {
                warnings.add(code);
            }
        }
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, versionId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("revision", revision == null ? 0 : revision);
        body.put("releaseNote", "t605 发布");
        body.put("confirmedWarnings", warnings);
        expectCode(post("/admin/process/processTemplate/publish/" + versionId)
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)), 200);
    }

    private JsonNode storedResult(long scenarioId) throws Exception {
        String json = jdbcTemplate.queryForObject(
                "SELECT last_result FROM oa_process_template_simulation_scenario WHERE id = ?",
                String.class, scenarioId);
        return objectMapper.readTree(json);
    }

    private static List<String> nodeIds(JsonNode run) {
        List<String> ids = new ArrayList<>();
        JsonNode steps = run.path("steps");
        if (steps.isArray()) {
            for (JsonNode step : steps) {
                ids.add(step.path("nodeId").asText());
            }
        }
        return ids;
    }

    private static String selectedBranch(JsonNode run) {
        JsonNode steps = run.path("steps");
        if (steps.isArray()) {
            for (JsonNode step : steps) {
                if ("CONDITION".equals(step.path("nodeType").asText())) {
                    return step.path("selectedBranchId").asText();
                }
            }
        }
        return "";
    }

    private static List<String> blockingCodes(JsonNode check) {
        List<String> codes = new ArrayList<>();
        for (JsonNode issue : check.path("blocking")) {
            codes.add(issue.path("code").asText(""));
        }
        return codes;
    }

    private static JsonNode itemByName(JsonNode rerun, String name) {
        for (JsonNode item : rerun.path("items")) {
            if (name.equals(item.path("name").asText())) {
                return item;
            }
        }
        throw new AssertionError("未找到场景: " + name + " in " + rerun);
    }

    private static List<String> changeTypes(JsonNode diff) {
        List<String> types = new ArrayList<>();
        for (JsonNode change : diff.path("changes")) {
            types.add(change.path("type").asText(""));
        }
        return types;
    }

    private static List<String> changeMessages(JsonNode diff) {
        List<String> messages = new ArrayList<>();
        for (JsonNode change : diff.path("changes")) {
            messages.add(change.path("message").asText(""));
        }
        return messages;
    }

    private void assertApiError(JsonNode response, int code, String message) {
        assertEquals(code, response.path("code").asInt(), response.toString());
        assertEquals(message, response.path("message").asText(), response.toString());
    }

    private void expectCode(RequestBuilder request, int expectedCode) throws Exception {
        mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(expectedCode));
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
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
                "SELECT id FROM sys_menu WHERE (path = ? OR perms = ?) AND is_deleted = 0 ORDER BY id LIMIT 1",
                Integer.class, pagePathOrPerm, pagePathOrPerm);
        assertNotNull(menuId, "缺少菜单/按钮种子: " + pagePathOrPerm);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                roleId, menuId);
    }

    private void insertDept(long id, String name) {
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, "
                + "status, is_deleted) VALUES (?, 0, ?, ?, 1, 1, 0)", id, ",0," + id + ",", name);
    }

    private void insertUser(long id, String username, String name, Long deptId) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, dept_id, "
                + "is_deleted) VALUES (?, ?, '', ?, 1, ?, 0)", id, username, name, deptId);
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    private void resetFixtures() {
        jdbcTemplate.update("DELETE FROM oa_process_template_simulation_scenario WHERE template_id IN "
                + "(SELECT id FROM oa_process_template_def WHERE name LIKE 't605%') "
                + "OR process_template_id IN (SELECT id FROM oa_process_template WHERE name LIKE 't605%')");
        jdbcTemplate.update("DELETE FROM oa_process_template_simulation WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't605%')");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't605%')");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't605%')");
        jdbcTemplate.update("DELETE FROM oa_process WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't605%')");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE name LIKE 't605%'");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE name LIKE 't605%'");
        jdbcTemplate.update("DELETE FROM attendance_leave_type WHERE id = ?", LEAVE_TYPE_ID);
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 6051 AND 6099");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id BETWEEN 60501 AND 60999");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id BETWEEN 60501 AND 60999");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 6051 AND 6099");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE id IN (?, ?)", DEPT_A, DEPT_B);
    }
}
