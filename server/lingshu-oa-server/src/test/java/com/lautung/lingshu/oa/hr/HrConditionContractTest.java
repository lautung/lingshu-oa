package com.lautung.lingshu.oa.hr;

import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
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
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 人事调岗/离职条件字段与组织负责人审批人来源合同（#595，ADR 0091/0092/0094）：
 * <ul>
 *   <li>调岗开放员工原部门、目标部门、目标岗位、生效日期；离职开放所属部门、离职日期；
 *       提交人仍是人事操作员，申请部门仍是提交人所在部门；</li>
 *   <li>模拟与真实 Flowable 在目标岗位、生效日期与离职日期条件上命中同一分支、同一审批人；</li>
 *   <li>原部门负责人与目标部门负责人按任务创建时的当前组织解析，分别落到员工原部门与目标部门
 *       负责人，不随发布时快照固化；</li>
 *   <li>发起时冻结条件快照，后续修改单据/组织不改变在途分流，只影响新任务创建时的负责人解析。</li>
 * </ul>
 *
 * <p>夹具统一 t595 前缀；日期使用固定日期，不依赖运行日。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_hr_condition;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class HrConditionContractTest {

    private static final long HR_DEPT = 5950L;
    private static final long RND_DEPT = 5951L;
    private static final long SALES_DEPT = 5952L;
    private static final long POST_DEV = 59501L;
    private static final long POST_SALES = 59502L;

    private static final long HR_OPERATOR = 1L;
    private static final long RND_LEADER = 59511L;
    private static final long SALES_LEADER = 59512L;
    private static final long APPROVER_1 = 59513L;
    private static final long APPROVER_2 = 59514L;
    private static final long OTHER_RND_LEADER = 59515L;
    private static final long OTHER_SALES_LEADER = 59516L;

    private static final String RND_LEADER_USERNAME = "t595-rnd-leader";
    private static final String SALES_LEADER_USERNAME = "t595-sales-leader";
    private static final String APPROVER_1_USERNAME = "t595-approver1";
    private static final String APPROVER_2_USERNAME = "t595-approver2";
    private static final String OTHER_RND_LEADER_USERNAME = "t595-rnd-leader2";
    private static final String OTHER_SALES_LEADER_USERNAME = "t595-sales-leader2";

    private static final LocalDate EFFECTIVE_BEFORE = LocalDate.of(2027, 1, 15);
    private static final LocalDate EFFECTIVE_AFTER = LocalDate.of(2027, 7, 15);
    private static final LocalDate LEAVE_BEFORE = LocalDate.of(2027, 5, 31);
    private static final LocalDate LEAVE_AFTER = LocalDate.of(2027, 8, 31);

    /** 调岗：目标岗位 + 目标部门 + 生效日期命中销售岗分支；原部门负责人先审，目标部门负责人加审。 */
    private static final String TRANSFER_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"原部门负责人审批",
               "approver":{"sourceType":"OLD_DEPT_LEADER"}},
              {"id":"cond_1","type":"CONDITION","name":"调岗目标分流",
               "branches":[
                 {"id":"branch_sales","name":"调往销售部销售岗且年初生效",
                  "groups":[{"conditions":[
                    {"field":"newDeptId","operator":"IN","value":"5952"},
                    {"field":"newPostId","operator":"EQ","value":"59502"},
                    {"field":"effectiveDate","operator":"BEFORE","value":"2027-06-01"}
                  ]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"目标部门负责人审批",
                            "approver":{"sourceType":"NEW_DEPT_LEADER"}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
            ]}
            """;

    /** 离职：员工所属部门 + 离职日期命中晚离职分支。 */
    private static final String RESIGN_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"人事审批",
               "approver":{"sourceType":"USER","targetId":59513}},
              {"id":"cond_1","type":"CONDITION","name":"离职日期分流",
               "branches":[
                 {"id":"branch_late","name":"研发部晚离职加审",
                  "groups":[{"conditions":[
                    {"field":"employeeDeptId","operator":"IN","value":"5951"},
                    {"field":"leaveDate","operator":"AFTER","value":"2027-06-30"}
                  ]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"晚离职加审",
                            "approver":{"sourceType":"USER","targetId":59514}}]}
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
    private Approval approval;

    @Autowired
    private TaskService taskService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private RepositoryService repositoryService;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        insertDept(HR_DEPT, "t595人事部", null);
        insertDept(RND_DEPT, "t595研发部", RND_LEADER);
        insertDept(SALES_DEPT, "t595销售部", SALES_LEADER);
        insertPost(POST_DEV, "t595研发岗");
        insertPost(POST_SALES, "t595销售岗");
        insertUser(RND_LEADER, RND_LEADER_USERNAME, "t595研发负责人", RND_DEPT);
        insertUser(SALES_LEADER, SALES_LEADER_USERNAME, "t595销售负责人", SALES_DEPT);
        insertUser(APPROVER_1, APPROVER_1_USERNAME, "t595审批人一", HR_DEPT);
        insertUser(APPROVER_2, APPROVER_2_USERNAME, "t595审批人二", HR_DEPT);
        insertUser(OTHER_RND_LEADER, OTHER_RND_LEADER_USERNAME, "t595研发新负责人", RND_DEPT);
        insertUser(OTHER_SALES_LEADER, OTHER_SALES_LEADER_USERNAME, "t595销售新负责人", SALES_DEPT);
        jdbcTemplate.update("UPDATE sys_user SET dept_id = ? WHERE id = ?", HR_DEPT, HR_OPERATOR);
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 WHERE dict_type = 'hr_resign_reason'");
    }

    @AfterEach
    void cleanFixtures() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        resetFixtures();
    }

    @Test
    void conditionFieldCatalogsSeparateSubmitterFromEmployee() throws Exception {
        JsonNode transferFields = conditionFields("hr.transfer");
        assertEquals(6, transferFields.size(), transferFields.toString());
        assertEquals(List.of("applicantId", "applicantDeptId", "employeeDeptId", "newDeptId",
                        "newPostId", "effectiveDate"),
                fieldNames(transferFields));
        assertEquals("申请人", transferFields.get(0).path("label").asText());
        assertEquals("USER", transferFields.get(0).path("type").asText());
        assertEquals("申请部门", transferFields.get(1).path("label").asText());
        assertEquals("DEPT", transferFields.get(1).path("type").asText());
        assertEquals("员工原部门", transferFields.get(2).path("label").asText());
        assertEquals("DEPT", transferFields.get(2).path("type").asText());
        assertEquals("目标部门", transferFields.get(3).path("label").asText());
        assertEquals("DEPT", transferFields.get(3).path("type").asText());
        assertEquals("目标岗位", transferFields.get(4).path("label").asText());
        assertEquals("OPTION", transferFields.get(4).path("type").asText());
        assertTrue(optionValuesOf(transferFields.get(4)).containsAll(List.of(
                String.valueOf(POST_DEV), String.valueOf(POST_SALES))),
                transferFields.get(4).toString());
        assertEquals("生效日期", transferFields.get(5).path("label").asText());
        assertEquals("DATE", transferFields.get(5).path("type").asText());

        JsonNode resignFields = conditionFields("hr.resign");
        assertEquals(4, resignFields.size(), resignFields.toString());
        assertEquals(List.of("applicantId", "applicantDeptId", "employeeDeptId", "leaveDate"),
                fieldNames(resignFields));
        assertEquals("所属部门", resignFields.get(2).path("label").asText());
        assertEquals("DEPT", resignFields.get(2).path("type").asText());
        assertEquals("离职日期", resignFields.get(3).path("label").asText());
        assertEquals("DATE", resignFields.get(3).path("type").asText());
    }

    @Test
    void transferConditionsRouteByTargetPostAndEffectiveDateInSimulationAndRealFlow() throws Exception {
        long versionId = publishVisualTemplate("t595调岗分流", "hr.transfer", TRANSFER_DESIGN,
                transferTestData(RND_DEPT, SALES_DEPT, POST_SALES, EFFECTIVE_BEFORE));

        // 模拟：销售岗 + 年初生效 → 命中目标部门负责人加审分支，两个负责人各按组织解析。
        JsonNode branchRun = simulate(versionId, HR_OPERATOR,
                transferTestData(RND_DEPT, SALES_DEPT, POST_SALES, EFFECTIVE_BEFORE));
        assertTrue(branchRun.path("success").asBoolean(), branchRun.toString());
        assertEquals("branch_sales", selectedBranch(branchRun));
        assertEquals(List.of("node_1", "cond_1", "node_2"), stepNodeIds(branchRun));
        assertEquals(List.of(RND_LEADER_USERNAME), stepApproverUsernames(branchRun, "node_1"));
        assertEquals(List.of(SALES_LEADER_USERNAME), stepApproverUsernames(branchRun, "node_2"));

        // 模拟：目标岗位不是销售岗 → 走默认分支，不增加目标部门负责人节点。
        JsonNode otherPostRun = simulate(versionId, HR_OPERATOR,
                transferTestData(RND_DEPT, SALES_DEPT, POST_DEV, EFFECTIVE_BEFORE));
        assertTrue(otherPostRun.path("success").asBoolean(), otherPostRun.toString());
        assertEquals("cond_1_default", selectedBranch(otherPostRun));
        assertEquals(List.of("node_1", "cond_1"), stepNodeIds(otherPostRun));

        // 模拟：目标部门不是销售部 → 同样走默认分支。
        JsonNode otherDeptRun = simulate(versionId, HR_OPERATOR,
                transferTestData(RND_DEPT, RND_DEPT, POST_SALES, EFFECTIVE_BEFORE));
        assertTrue(otherDeptRun.path("success").asBoolean(), otherDeptRun.toString());
        assertEquals("cond_1_default", selectedBranch(otherDeptRun));

        // 模拟：生效日期晚于阈值 → 同样走默认分支。
        JsonNode lateRun = simulate(versionId, HR_OPERATOR,
                transferTestData(RND_DEPT, SALES_DEPT, POST_SALES, EFFECTIVE_AFTER));
        assertTrue(lateRun.path("success").asBoolean(), lateRun.toString());
        assertEquals("cond_1_default", selectedBranch(lateRun));

        // 真实发起：人事操作员代研发部员工调往销售部销售岗，申请部门仍是人事部。
        long employeeId = insertEmployee("T5951001", "t595甲", RND_DEPT, POST_DEV);
        long transferId = createTransfer(employeeId, SALES_DEPT, POST_SALES, EFFECTIVE_BEFORE,
                "t595调岗");
        submitTransfer(transferId, "t595-transfer-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        long processId = processIdOf("hr.transfer", transferId);
        ConditionSnapshot snapshot = snapshotOf(processId);
        assertEquals(String.valueOf(HR_OPERATOR), snapshot.field("applicantId").orElseThrow().value());
        assertEquals(String.valueOf(HR_DEPT),
                snapshot.field("applicantDeptId").orElseThrow().value());
        assertEquals(String.valueOf(RND_DEPT),
                snapshot.field("employeeDeptId").orElseThrow().value());
        assertEquals(String.valueOf(SALES_DEPT),
                snapshot.field("newDeptId").orElseThrow().value());
        assertEquals(String.valueOf(POST_SALES),
                snapshot.field("newPostId").orElseThrow().value());
        assertEquals(EFFECTIVE_BEFORE.toString(),
                snapshot.field("effectiveDate").orElseThrow().value());

        assertTaskAssigned(processId, RND_LEADER_USERNAME);
        decide(processId, RND_LEADER, RND_LEADER_USERNAME, 1);
        assertEquals("branch_sales", conditionRecordBranch(processId));
        assertTaskAssigned(processId, SALES_LEADER_USERNAME);
        decide(processId, SALES_LEADER, SALES_LEADER_USERNAME, 1);
        assertEquals(2, processStatus(processId));
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, transferId));
        assertEquals(SALES_DEPT, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM hr_employee WHERE id = ?", Long.class, employeeId));
        assertEquals(POST_SALES, jdbcTemplate.queryForObject(
                "SELECT post_id FROM hr_employee WHERE id = ?", Long.class, employeeId));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee_change WHERE business_type = "
                + "'hr.transfer' AND business_id = " + transferId + " AND old_dept_id = " + RND_DEPT
                + " AND dept_id = " + SALES_DEPT + " AND operator_user_id = " + HR_OPERATOR));

        // 真实发起（目标岗位不满足）：默认分支，原部门负责人审批后直接通过。
        long secondEmployee = insertEmployee("T5951002", "t595乙", RND_DEPT, POST_DEV);
        long secondTransfer = createTransfer(secondEmployee, SALES_DEPT, POST_DEV, EFFECTIVE_BEFORE,
                "t595调岗默认");
        submitTransfer(secondTransfer, "t595-transfer-2")
                .andExpect(jsonPath("$.code").value(200));
        long secondProcess = processIdOf("hr.transfer", secondTransfer);
        assertTaskAssigned(secondProcess, RND_LEADER_USERNAME);
        decide(secondProcess, RND_LEADER, RND_LEADER_USERNAME, 1);
        assertEquals("cond_1_default", conditionRecordBranch(secondProcess));
        assertEquals(2, processStatus(secondProcess));
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, secondTransfer));
    }

    @Test
    void oldAndNewDeptLeadersResolveFromOrganizationAtTaskCreation() throws Exception {
        long versionId = publishVisualTemplate("t595调岗动态负责人", "hr.transfer",
                TRANSFER_DESIGN, transferTestData(RND_DEPT, SALES_DEPT, POST_SALES,
                        EFFECTIVE_BEFORE));
        // 发布与模拟时负责人仍是初始两人；提交前调整组织负责人。
        jdbcTemplate.update("UPDATE sys_dept SET leader_user_id = ? WHERE id = ?",
                OTHER_RND_LEADER, RND_DEPT);
        jdbcTemplate.update("UPDATE sys_dept SET leader_user_id = ? WHERE id = ?",
                OTHER_SALES_LEADER, SALES_DEPT);

        long employeeId = insertEmployee("T5952001", "t595丙", RND_DEPT, POST_DEV);
        long transferId = createTransfer(employeeId, SALES_DEPT, POST_SALES, EFFECTIVE_BEFORE,
                "t595调岗换负责人");
        submitTransfer(transferId, "t595-transfer-3")
                .andExpect(jsonPath("$.code").value(200));
        long processId = processIdOf("hr.transfer", transferId);

        // 首任务按任务创建时的当前组织解析到研发部新负责人，而非发布时的旧负责人。
        assertTaskAssigned(processId, OTHER_RND_LEADER_USERNAME);
        decide(processId, OTHER_RND_LEADER, OTHER_RND_LEADER_USERNAME, 1);
        assertEquals("branch_sales", conditionRecordBranch(processId));
        assertTaskAssigned(processId, OTHER_SALES_LEADER_USERNAME);
        decide(processId, OTHER_SALES_LEADER, OTHER_SALES_LEADER_USERNAME, 1);
        assertEquals(2, processStatus(processId));
    }

    @Test
    void resignConditionsRouteByEmployeeDeptAndLeaveDateAndFreezeSubmitterDept() throws Exception {
        long versionId = publishVisualTemplate("t595离职分流", "hr.resign", RESIGN_DESIGN,
                resignTestData(RND_DEPT, LEAVE_AFTER));

        JsonNode lateRun = simulate(versionId, HR_OPERATOR,
                resignTestData(RND_DEPT, LEAVE_AFTER));
        assertTrue(lateRun.path("success").asBoolean(), lateRun.toString());
        assertEquals("branch_late", selectedBranch(lateRun));
        assertEquals(List.of("node_1", "cond_1", "node_2"), stepNodeIds(lateRun));

        JsonNode earlyRun = simulate(versionId, HR_OPERATOR,
                resignTestData(RND_DEPT, LEAVE_BEFORE));
        assertTrue(earlyRun.path("success").asBoolean(), earlyRun.toString());
        assertEquals("cond_1_default", selectedBranch(earlyRun));
        assertEquals(List.of("node_1", "cond_1"), stepNodeIds(earlyRun));

        JsonNode otherDeptRun = simulate(versionId, HR_OPERATOR,
                resignTestData(SALES_DEPT, LEAVE_AFTER));
        assertTrue(otherDeptRun.path("success").asBoolean(), otherDeptRun.toString());
        assertEquals("cond_1_default", selectedBranch(otherDeptRun));

        long employeeId = insertEmployee("T5953001", "t595丁", RND_DEPT, POST_DEV);
        long resignId = createResign(employeeId, LEAVE_AFTER, "1", "t595交接");
        submitResign(resignId, "t595-resign-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        long processId = processIdOf("hr.resign", resignId);
        ConditionSnapshot snapshot = snapshotOf(processId);
        assertEquals(String.valueOf(HR_OPERATOR), snapshot.field("applicantId").orElseThrow().value());
        assertEquals(String.valueOf(HR_DEPT),
                snapshot.field("applicantDeptId").orElseThrow().value());
        assertEquals(String.valueOf(RND_DEPT),
                snapshot.field("employeeDeptId").orElseThrow().value());
        assertEquals(LEAVE_AFTER.toString(),
                snapshot.field("leaveDate").orElseThrow().value());

        assertTaskAssigned(processId, APPROVER_1_USERNAME);
        decide(processId, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals("branch_late", conditionRecordBranch(processId));
        assertTaskAssigned(processId, APPROVER_2_USERNAME);
        decide(processId, APPROVER_2, APPROVER_2_USERNAME, 1);
        assertEquals(2, processStatus(processId));
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_resign WHERE id = ?", Integer.class, resignId));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_employee WHERE id = ?", Integer.class, employeeId));
    }

    // ---------------------------------------------------------------- helpers

    private JsonNode conditionFields(String businessType) throws Exception {
        String body = mockMvc.perform(get("/admin/process/processTemplate/conditionFields")
                        .param("businessType", businessType)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data");
    }

    private static List<String> fieldNames(JsonNode fields) {
        List<String> names = new ArrayList<>();
        for (JsonNode field : fields) {
            names.add(field.path("field").asText());
        }
        return names;
    }

    private static List<String> optionValuesOf(JsonNode field) {
        List<String> values = new ArrayList<>();
        for (JsonNode option : field.path("options")) {
            values.add(option.path("value").asText());
        }
        return values;
    }

    private static Map<String, Object> transferTestData(long oldDept, long newDept, long newPost,
                                                        LocalDate effectiveDate) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("employeeDeptId", String.valueOf(oldDept));
        data.put("newDeptId", String.valueOf(newDept));
        data.put("newPostId", String.valueOf(newPost));
        data.put("effectiveDate", effectiveDate.toString());
        return data;
    }

    private static Map<String, Object> resignTestData(long deptId, LocalDate leaveDate) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("employeeDeptId", String.valueOf(deptId));
        data.put("leaveDate", leaveDate.toString());
        return data;
    }

    private long publishVisualTemplate(String name, String businessType, String design,
                                       Map<String, Object> simulationData) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("purpose", "BUSINESS");
        body.put("businessType", businessType);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", "[]");
        body.put("formOptions", "{}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        Map<String, Object> saved = jdbcTemplate.queryForMap(
                "SELECT id, template_id FROM oa_process_template WHERE name = ? "
                        + "ORDER BY id DESC LIMIT 1", name);
        long versionId = ((Number) saved.get("id")).longValue();
        long templateId = ((Number) saved.get("template_id")).longValue();

        JsonNode run = simulate(versionId, HR_OPERATOR, simulationData);
        assertTrue(run.path("success").asBoolean(), run.toString());

        JsonNode check = publishCheck(versionId);
        assertEquals(0, check.path("blocking").size(), check.toString());
        List<String> warnings = new ArrayList<>();
        for (JsonNode warning : check.path("warnings")) {
            String code = warning.path("code").asText("");
            if (!code.isEmpty()) {
                warnings.add(code);
            }
        }
        Map<String, Object> publishBody = new LinkedHashMap<>();
        publishBody.put("revision", check.path("revision").asLong());
        publishBody.put("releaseNote", "t595发布");
        if (!warnings.isEmpty()) {
            publishBody.put("confirmedWarnings", warnings);
        }
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(publishBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = ?", businessType);
        jdbcTemplate.update("INSERT INTO oa_business_template "
                + "(business_type, process_template_id, is_deleted) VALUES (?, ?, 0)",
                businessType, templateId);
        return versionId;
    }

    private JsonNode publishCheck(long versionId) throws Exception {
        String body = mockMvc.perform(get("/admin/process/processTemplate/publishCheck/" + versionId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data");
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

    private static String selectedBranch(JsonNode run) {
        for (JsonNode step : run.path("steps")) {
            if ("CONDITION".equals(step.path("nodeType").asText())) {
                return step.path("selectedBranchId").asText(null);
            }
        }
        return null;
    }

    private static List<String> stepNodeIds(JsonNode run) {
        List<String> ids = new ArrayList<>();
        for (JsonNode step : run.path("steps")) {
            ids.add(step.path("nodeId").asText());
        }
        return ids;
    }

    private static List<String> stepApproverUsernames(JsonNode run, String nodeId) {
        for (JsonNode step : run.path("steps")) {
            if (!nodeId.equals(step.path("nodeId").asText())) {
                continue;
            }
            List<String> usernames = new ArrayList<>();
            for (JsonNode approver : step.path("approvers")) {
                usernames.add(approver.path("username").asText());
            }
            return usernames;
        }
        return List.of();
    }

    private long createTransfer(long employeeId, long newDeptId, long newPostId,
                                LocalDate effectiveDate, String reason) throws Exception {
        mockMvc.perform(post("/admin/hr/transfer/save").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"employeeId\":" + employeeId + ",\"newDeptId\":" + newDeptId
                                + ",\"newPostId\":" + newPostId + ",\"effectiveDate\":\""
                                + effectiveDate + "\",\"reason\":\"" + reason + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        Long id = jdbcTemplate.queryForObject(
                "SELECT max(id) FROM hr_transfer WHERE employee_id = ?", Long.class, employeeId);
        assertNotNull(id);
        return id;
    }

    private ResultActions submitTransfer(long id, String key) throws Exception {
        return mockMvc.perform(post("/admin/hr/transfer/" + id + "/submit")
                .header("token", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"idempotencyKey\":\"" + key + "\"}"));
    }

    private long createResign(long employeeId, LocalDate leaveDate, String reasonCode,
                              String handoverNote) throws Exception {
        mockMvc.perform(post("/admin/hr/resign/save").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"employeeId\":" + employeeId + ",\"leaveDate\":\"" + leaveDate
                                + "\",\"reasonCode\":\"" + reasonCode + "\",\"handoverNote\":\""
                                + handoverNote + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        Long id = jdbcTemplate.queryForObject(
                "SELECT max(id) FROM hr_resign WHERE employee_id = ?", Long.class, employeeId);
        assertNotNull(id);
        return id;
    }

    private ResultActions submitResign(long id, String key) throws Exception {
        return mockMvc.perform(post("/admin/hr/resign/" + id + "/submit")
                .header("token", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"idempotencyKey\":\"" + key + "\"}"));
    }

    private void decide(long processId, long approverId, String username, int status) {
        String instanceId = instanceIdOf(processId);
        Task task = taskService.createTaskQuery().processInstanceId(instanceId).singleResult();
        assertNotNull(task, "应存在待处理任务");
        assertEquals(username, task.getAssignee());
        ApprovalVo vo = new ApprovalVo();
        vo.setProcessId(processId);
        vo.setTaskId(task.getId());
        vo.setStatus(status);
        approval.approve(user(approverId, username), vo);
    }

    private void assertTaskAssigned(long processId, String username) {
        Task task = taskService.createTaskQuery()
                .processInstanceId(instanceIdOf(processId)).singleResult();
        assertNotNull(task, "应存在待处理任务");
        assertEquals(username, task.getAssignee());
    }

    private static SysUser user(long id, String username) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(username);
        return user;
    }

    private String instanceIdOf(long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?", String.class, processId);
    }

    private long processIdOf(String businessType, long businessId) {
        Long id = jdbcTemplate.queryForObject("SELECT id FROM oa_process "
                + "WHERE business_type = ? AND business_id = ? ORDER BY id DESC LIMIT 1",
                Long.class, businessType, businessId);
        assertNotNull(id);
        return id;
    }

    private int processStatus(long processId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        return status == null ? -99 : status;
    }

    private ConditionSnapshot snapshotOf(long processId) {
        String json = jdbcTemplate.queryForObject(
                "SELECT condition_snapshot FROM oa_process WHERE id = ?", String.class, processId);
        assertNotNull(json);
        return ConditionSnapshot.parse(json);
    }

    private String conditionRecordBranch(long processId) {
        return jdbcTemplate.queryForObject("SELECT selected_branch_id FROM oa_process_condition_record "
                + "WHERE process_id = ? AND condition_node_id = 'cond_1'", String.class, processId);
    }

    private String adminToken() {
        return authTokens.token(HR_OPERATOR, "admin");
    }

    private void insertDept(long id, String name, Long leaderUserId) {
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, leader_user_id, "
                + "sort_value, status, is_deleted) VALUES (?, 0, ?, ?, ?, 1, 1, 0)",
                id, ",0," + id + ",", name, leaderUserId);
    }

    private void insertPost(long id, String name) {
        jdbcTemplate.update("INSERT INTO sys_post (id, post_code, name, sort_value, status, "
                + "is_deleted) VALUES (?, ?, ?, 1, 1, 0)", id, "t595_" + id, name);
    }

    private void insertUser(long id, String username, String name, Long deptId) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, phone, dept_id, "
                + "status, token_version, is_deleted) VALUES (?, ?, '', ?, '13800059500', ?, 1, 0, 0)",
                id, username, name, deptId);
    }

    private long insertEmployee(String employeeNo, String name, long deptId, long postId) {
        jdbcTemplate.update("INSERT INTO hr_employee (employee_no, user_id, name, phone, gender, "
                + "dept_id, post_id, hire_date, status, is_deleted) "
                + "VALUES (?, NULL, ?, '13800059501', 0, ?, ?, ?, 1, 0)",
                employeeNo, name, deptId, postId, LocalDate.of(2026, 1, 5));
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE employee_no = ? AND is_deleted = 0",
                Long.class, employeeNo);
        assertNotNull(id);
        return id;
    }

    private int count(String sql) {
        Integer result = jdbcTemplate.queryForObject(sql, Integer.class);
        return result == null ? 0 : result;
    }

    private void resetFixtures() {
        String employees = "(SELECT id FROM hr_employee WHERE employee_no LIKE 'T595%')";
        jdbcTemplate.update("DELETE FROM hr_employee_change WHERE employee_id IN " + employees);
        jdbcTemplate.update("DELETE FROM hr_employee_contract WHERE employee_id IN " + employees);
        jdbcTemplate.update("DELETE FROM hr_transfer WHERE employee_id IN " + employees);
        jdbcTemplate.update("DELETE FROM hr_resign WHERE employee_id IN " + employees);
        jdbcTemplate.update("DELETE FROM hr_employee WHERE employee_no LIKE 'T595%'");
        jdbcTemplate.update("DELETE FROM oa_process_condition_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type IN ('hr.transfer','hr.resign'))");
        jdbcTemplate.update("DELETE FROM oa_process_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type IN ('hr.transfer','hr.resign'))");
        jdbcTemplate.update("DELETE FROM oa_process_cc WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type IN ('hr.transfer','hr.resign'))");
        jdbcTemplate.update("DELETE FROM oa_process_add_sign_task WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type IN ('hr.transfer','hr.resign'))");
        jdbcTemplate.update("DELETE FROM oa_process WHERE business_type IN "
                + "('hr.transfer','hr.resign')");
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type IN "
                + "('hr.transfer','hr.resign')");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't595%')");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE name LIKE 't595%'");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE name LIKE 't595%'");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 't595-%' AND id <> 1");
        jdbcTemplate.update("DELETE FROM sys_post WHERE post_code LIKE 't595_%'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE 't595%'");
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 WHERE dict_type = 'hr_resign_reason'");
    }
}
