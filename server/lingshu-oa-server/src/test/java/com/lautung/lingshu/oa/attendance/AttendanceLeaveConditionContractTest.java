package com.lautung.lingshu.oa.attendance;

import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.model.attendance.AttendanceApplyStatus;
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
 * 请假按假期类型、定稿天数与小时数分流的合同（#593，ADR 0091/0092/0094）：
 * <ul>
 *   <li>条件字段目录声明申请人、申请部门、假期类型（带类型选项）、请假天数与请假小时数；</li>
 *   <li>3 天与 4 天阈值下模拟与真实 Flowable 命中同一分支、同一审批人，判断记录可对照；</li>
 *   <li>天数与小时数取服务端按考勤日历及班次定稿的值，受理时冻结进条件快照；</li>
 *   <li>在途期间调整日历不改变已冻结路径；撤回重提重新定稿，同键重试不重复发起。</li>
 * </ul>
 *
 * <p>夹具统一 t593 前缀；请假区间使用固定周（2026-12-07 周一为起点的三个周），避免依赖运行日。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_attendance_leave_condition;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class AttendanceLeaveConditionContractTest {

    private static final long APPLICANT = 59301L;
    private static final long SAME_DEPT_APPLICANT = 59302L;
    private static final long OTHER_DEPT_APPLICANT = 59303L;
    private static final long APPROVER_1 = 59311L;
    private static final long APPROVER_2 = 59312L;

    private static final long DEPT_ID = 5930L;
    private static final long OTHER_DEPT_ID = 5931L;
    private static final long ANNUAL_TYPE_ID = 59301L;
    private static final long PERSONAL_TYPE_ID = 59302L;
    private static final long DISABLED_TYPE_ID = 59303L;
    private static final long SHIFT_ID = 5931L;
    private static final long GROUP_ID = 5931L;

    private static final String APPLICANT_USERNAME = "t593-applicant";
    private static final String SAME_DEPT_USERNAME = "t593-same-dept";
    private static final String OTHER_DEPT_USERNAME = "t593-other-dept";
    private static final String APPROVER_1_USERNAME = "t593-approver1";
    private static final String APPROVER_2_USERNAME = "t593-approver2";

    /** 2026-12-07 周一；3 天 = 12-07..12-09。 */
    private static final LocalDate WEEK_A_MONDAY = LocalDate.of(2026, 12, 7);
    /** 2026-12-14 周一至 12-17 周四：4 天阈值与在途调整日历用例。 */
    private static final LocalDate WEEK_B_MONDAY = LocalDate.of(2026, 12, 14);
    private static final LocalDate WEEK_B_THURSDAY = LocalDate.of(2026, 12, 17);
    /** 2027-01-04 周一至 01-07 周四：撤回重提用例。 */
    private static final LocalDate WEEK_C_MONDAY = LocalDate.of(2027, 1, 4);
    private static final LocalDate WEEK_C_THURSDAY = LocalDate.of(2027, 1, 7);

    private static final String LONG_LEAVE_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"USER","targetId":59311}},
              {"id":"cond_1","type":"CONDITION","name":"长假加审",
               "branches":[
                 {"id":"branch_long","name":"年假满 4 天加审",
                  "groups":[{"conditions":[
                    {"field":"leaveTypeId","operator":"EQ","value":"59301"},
                    {"field":"leaveDays","operator":"GT","value":"3"},
                    {"field":"leaveHours","operator":"GTE","value":"32"}
                  ]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"长假加审",
                            "approver":{"sourceType":"USER","targetId":59312}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
            ]}
            """;

    private static final String APPLICANT_DEPT_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"USER","targetId":59311}},
              {"id":"cond_1","type":"CONDITION","name":"申请人与部门分流",
               "branches":[
                 {"id":"branch_applicant","name":"指定申请人加审",
                  "groups":[{"conditions":[{"field":"applicantId","operator":"IN","value":"59301"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"申请人加审",
                            "approver":{"sourceType":"USER","targetId":59312}}]},
                 {"id":"branch_dept","name":"指定部门加审",
                  "groups":[{"conditions":[{"field":"applicantDeptId","operator":"IN","value":"5930"}]}],
                  "nodes":[{"id":"node_3","type":"APPROVAL","name":"部门加审",
                            "approver":{"sourceType":"USER","targetId":59312}}]}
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
        insertUser(APPLICANT, APPLICANT_USERNAME, "t593申请人", DEPT_ID);
        insertUser(SAME_DEPT_APPLICANT, SAME_DEPT_USERNAME, "t593同部门", DEPT_ID);
        insertUser(OTHER_DEPT_APPLICANT, OTHER_DEPT_USERNAME, "t593他部门", OTHER_DEPT_ID);
        insertUser(APPROVER_1, APPROVER_1_USERNAME, "t593部门审批人", DEPT_ID);
        insertUser(APPROVER_2, APPROVER_2_USERNAME, "t593长假审批人", DEPT_ID);

        jdbcTemplate.update("INSERT INTO attendance_shift (id, name, start_time, end_time, "
                + "lunch_start, lunch_end, grace_minutes, create_time, update_time, is_deleted) "
                + "VALUES (?, 't593标准班', '09:00:00', '18:00:00', '12:00:00', '13:00:00', "
                + "0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)", SHIFT_ID);
        jdbcTemplate.update("INSERT INTO attendance_group (id, name, shift_id, workdays, remark, "
                + "create_time, update_time, is_deleted) "
                + "VALUES (?, 't593考勤组', ?, '1,2,3,4,5', '', CURRENT_TIMESTAMP, "
                + "CURRENT_TIMESTAMP, 0)", GROUP_ID, SHIFT_ID);
        insertMember(APPLICANT);
        insertMember(SAME_DEPT_APPLICANT);
        insertMember(OTHER_DEPT_APPLICANT);

        insertLeaveType(ANNUAL_TYPE_ID, "t593年假", 1, 1);
        insertLeaveType(PERSONAL_TYPE_ID, "t593事假", 1, 2);
        insertLeaveType(DISABLED_TYPE_ID, "t593停用假", 0, 3);
    }

    @AfterEach
    void cleanFixtures() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        resetFixtures();
    }

    @Test
    void conditionFieldCatalogDeclaresLeaveFieldsWithLeaveTypeOptions() throws Exception {
        JsonNode fields = conditionFields("attendance.leave");
        assertEquals(5, fields.size(), fields.toString());
        assertEquals("applicantId", fields.get(0).path("field").asText());
        assertEquals("申请人", fields.get(0).path("label").asText());
        assertEquals("USER", fields.get(0).path("type").asText());
        assertEquals(List.of("IN", "NOT_IN"), operatorsOf(fields.get(0)));
        assertEquals("applicantDeptId", fields.get(1).path("field").asText());
        assertEquals("申请部门", fields.get(1).path("label").asText());
        assertEquals("DEPT", fields.get(1).path("type").asText());
        assertEquals(List.of("IN", "NOT_IN"), operatorsOf(fields.get(1)));
        assertEquals("leaveTypeId", fields.get(2).path("field").asText());
        assertEquals("假期类型", fields.get(2).path("label").asText());
        assertEquals("OPTION", fields.get(2).path("type").asText());
        assertEquals(List.of("EQ", "NE", "ONE_OF"), operatorsOf(fields.get(2)));
        assertTrue(optionLabelsOf(fields.get(2)).containsAll(
                List.of("t593年假", "t593事假", "t593停用假")), fields.get(2).toString());
        assertTrue(optionValuesOf(fields.get(2)).containsAll(List.of(
                String.valueOf(ANNUAL_TYPE_ID), String.valueOf(PERSONAL_TYPE_ID),
                String.valueOf(DISABLED_TYPE_ID))), fields.get(2).toString());
        assertEquals("leaveDays", fields.get(3).path("field").asText());
        assertEquals("请假天数", fields.get(3).path("label").asText());
        assertEquals("NUMBER", fields.get(3).path("type").asText());
        assertEquals(List.of("GT", "GTE", "EQ", "NE", "LT", "LTE", "BETWEEN"),
                operatorsOf(fields.get(3)));
        assertEquals("leaveHours", fields.get(4).path("field").asText());
        assertEquals("请假小时数", fields.get(4).path("label").asText());
        assertEquals("NUMBER", fields.get(4).path("type").asText());
    }

    @Test
    void threeVsFourDaysSimulationMatchesRealFlowablePath() throws Exception {
        long versionId = publishLeaveTemplate("t593长假加审", LONG_LEAVE_DESIGN, fourDayTestData());

        JsonNode threeDays = simulate(versionId, APPLICANT, threeDayTestData());
        assertTrue(threeDays.path("success").asBoolean(), threeDays.toString());
        assertEquals("cond_1_default", selectedBranch(threeDays));
        assertEquals(List.of("node_1", "cond_1"), stepNodeIds(threeDays));

        JsonNode fourDays = simulate(versionId, APPLICANT, fourDayTestData());
        assertTrue(fourDays.path("success").asBoolean(), fourDays.toString());
        assertEquals("branch_long", selectedBranch(fourDays));
        assertEquals(List.of("node_1", "cond_1", "node_2"), stepNodeIds(fourDays));

        // 假期类型、小时数各自不满足时都走默认分支。
        Map<String, Object> otherType = fourDayTestData();
        otherType.put("leaveTypeId", String.valueOf(PERSONAL_TYPE_ID));
        assertEquals("cond_1_default", selectedBranch(simulate(versionId, APPLICANT, otherType)));
        Map<String, Object> shortHours = fourDayTestData();
        shortHours.put("leaveHours", "31.99");
        assertEquals("cond_1_default", selectedBranch(simulate(versionId, APPLICANT, shortHours)));

        // 真实 3 天：日历定稿 3 天/24 小时，冻结进快照，默认分支直接通过。
        long leave3 = createLeaveDraft(APPLICANT, ANNUAL_TYPE_ID, WEEK_A_MONDAY,
                WEEK_A_MONDAY.plusDays(2));
        submitLeave(leave3, APPLICANT, "t593-3d")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.days").value(3))
                .andExpect(jsonPath("$.data.hours").value(24.0))
                .andExpect(jsonPath("$.data.status").value(AttendanceApplyStatus.SUBMITTED.code()));
        long process3 = processIdOf(leave3);
        ConditionSnapshot snapshot3 = snapshotOf(process3);
        assertEquals("59301", snapshot3.field("leaveTypeId").orElseThrow().value());
        assertEquals("3", snapshot3.field("leaveDays").orElseThrow().value());
        assertEquals("24.00", snapshot3.field("leaveHours").orElseThrow().value());
        assertEquals("59301", snapshot3.field("applicantId").orElseThrow().value());
        assertEquals("5930", snapshot3.field("applicantDeptId").orElseThrow().value());
        decide(process3, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals(2, processStatus(process3));
        assertEquals(selectedBranch(threeDays), conditionRecordBranch(process3));
        assertEquals(0L, taskService.createTaskQuery().processInstanceId(instanceIdOf(process3)).count());

        // 真实 4 天：定稿 4 天/32 小时，命中长假加审分支并增加第二道审批。
        long leave4 = createLeaveDraft(APPLICANT, ANNUAL_TYPE_ID, WEEK_B_MONDAY, WEEK_B_THURSDAY);
        submitLeave(leave4, APPLICANT, "t593-4d")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.days").value(4))
                .andExpect(jsonPath("$.data.hours").value(32.0));
        long process4 = processIdOf(leave4);
        ConditionSnapshot snapshot4 = snapshotOf(process4);
        assertEquals("4", snapshot4.field("leaveDays").orElseThrow().value());
        assertEquals("32.00", snapshot4.field("leaveHours").orElseThrow().value());
        decide(process4, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals(1, processStatus(process4));
        assertEquals(selectedBranch(fourDays), conditionRecordBranch(process4));
        assertTaskAssigned(process4, APPROVER_2_USERNAME);
        decide(process4, APPROVER_2, APPROVER_2_USERNAME, 1);
        assertEquals(2, processStatus(process4));
    }

    @Test
    void calendarChangeAfterStartDoesNotAlterInFlightPath() throws Exception {
        publishLeaveTemplate("t593长假冻结", LONG_LEAVE_DESIGN, fourDayTestData());

        long leave = createLeaveDraft(APPLICANT, ANNUAL_TYPE_ID, WEEK_B_MONDAY, WEEK_B_THURSDAY);
        submitLeave(leave, APPLICANT, "t593-freeze")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.days").value(4))
                .andExpect(jsonPath("$.data.hours").value(32.0));
        long processId = processIdOf(leave);

        // 在途期间调整日历：周四改为休假日，同样的 4 天区间现在只剩 3 个工作日。
        insertHoliday(WEEK_B_THURSDAY, "t593调整休假日", 1);
        long newLeave = createLeaveDraft(SAME_DEPT_APPLICANT, ANNUAL_TYPE_ID,
                WEEK_B_MONDAY, WEEK_B_THURSDAY);
        submitLeave(newLeave, SAME_DEPT_APPLICANT, "t593-freeze-new")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.days").value(3))
                .andExpect(jsonPath("$.data.hours").value(24.0));
        ConditionSnapshot newSnapshot = snapshotOf(processIdOf(newLeave));
        assertEquals("3", newSnapshot.field("leaveDays").orElseThrow().value());
        assertEquals("24.00", newSnapshot.field("leaveHours").orElseThrow().value());

        // 在途审批继续按受理时冻结的 4 天/32 小时走长假加审分支。
        decide(processId, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals("branch_long", conditionRecordBranch(processId));
        assertTaskAssigned(processId, APPROVER_2_USERNAME);
        ConditionSnapshot frozen = snapshotOf(processId);
        assertEquals("4", frozen.field("leaveDays").orElseThrow().value());
        assertEquals("32.00", frozen.field("leaveHours").orElseThrow().value());
    }

    @Test
    void withdrawThenResubmitReFinalizesWhileSameKeyReplayDoesNotReinitiate() throws Exception {
        publishLeaveTemplate("t593长假撤回重提", LONG_LEAVE_DESIGN, fourDayTestData());

        long leave = createLeaveDraft(APPLICANT, ANNUAL_TYPE_ID, WEEK_C_MONDAY, WEEK_C_THURSDAY);
        submitLeave(leave, APPLICANT, "t593-replay-1")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.days").value(4))
                .andExpect(jsonPath("$.data.hours").value(32.0));
        long firstProcess = processIdOf(leave);
        assertEquals("4", snapshotOf(firstProcess).field("leaveDays").orElseThrow().value());

        // 已有请求重试：同键返回原审批，不新增审批行、不改冻结快照。
        submitLeave(leave, APPLICANT, "t593-replay-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.approval.processId").value(firstProcess));
        assertEquals(1L, processCountOf(leave));
        assertEquals("4", snapshotOf(firstProcess).field("leaveDays").orElseThrow().value());
        assertEquals(1L, runtimeService.createProcessInstanceQuery().count());

        approval.withdraw(user(APPLICANT, APPLICANT_USERNAME), firstProcess);
        assertLeaveStatus(leave, AttendanceApplyStatus.WITHDRAWN.code());
        assertEquals(-2, processStatus(firstProcess));

        // 撤回后调整日历：周四改为休假日，重新提交按当前日历重新定稿为 3 天/24 小时。
        insertHoliday(WEEK_C_THURSDAY, "t593重提休假日", 1);
        submitLeave(leave, APPLICANT, "t593-replay-2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.days").value(3))
                .andExpect(jsonPath("$.data.hours").value(24.0))
                .andExpect(jsonPath("$.data.status").value(AttendanceApplyStatus.SUBMITTED.code()));
        assertEquals(2L, processCountOf(leave));
        long secondProcess = processIdOf(leave);
        assertTrue(secondProcess != firstProcess, "重新提交应生成新的审批");
        ConditionSnapshot secondSnapshot = snapshotOf(secondProcess);
        assertEquals("3", secondSnapshot.field("leaveDays").orElseThrow().value());
        assertEquals("24.00", secondSnapshot.field("leaveHours").orElseThrow().value());
        // 旧审批快照保持受理时的 4 天/32 小时不变。
        assertEquals("4", snapshotOf(firstProcess).field("leaveDays").orElseThrow().value());
        assertEquals("32.00", snapshotOf(firstProcess).field("leaveHours").orElseThrow().value());

        decide(secondProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals("cond_1_default", conditionRecordBranch(secondProcess));
        assertEquals(2, processStatus(secondProcess));
        assertEquals(0L, taskService.createTaskQuery()
                .processInstanceId(instanceIdOf(secondProcess)).count());
    }

    @Test
    void applicantAndDepartmentConditionsRouteByServerSnapshot() throws Exception {
        long versionId = publishLeaveTemplate("t593申请人与部门", APPLICANT_DEPT_DESIGN, Map.of());

        JsonNode applicantRun = simulate(versionId, APPLICANT, Map.of());
        assertTrue(applicantRun.path("success").asBoolean(), applicantRun.toString());
        assertEquals("branch_applicant", selectedBranch(applicantRun));
        JsonNode sameDeptRun = simulate(versionId, SAME_DEPT_APPLICANT, Map.of());
        assertTrue(sameDeptRun.path("success").asBoolean(), sameDeptRun.toString());
        assertEquals("branch_dept", selectedBranch(sameDeptRun));
        JsonNode otherDeptRun = simulate(versionId, OTHER_DEPT_APPLICANT, Map.of());
        assertTrue(otherDeptRun.path("success").asBoolean(), otherDeptRun.toString());
        assertEquals("cond_1_default", selectedBranch(otherDeptRun));

        long applicantLeave = createLeaveDraft(APPLICANT, ANNUAL_TYPE_ID,
                WEEK_A_MONDAY, WEEK_A_MONDAY);
        submitLeave(applicantLeave, APPLICANT, "t593-applicant-branch")
                .andExpect(jsonPath("$.code").value(200));
        long applicantProcess = processIdOf(applicantLeave);
        ConditionSnapshot applicantSnapshot = snapshotOf(applicantProcess);
        assertEquals("59301", applicantSnapshot.field("applicantId").orElseThrow().value());
        assertEquals("5930", applicantSnapshot.field("applicantDeptId").orElseThrow().value());
        decide(applicantProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals("branch_applicant", conditionRecordBranch(applicantProcess));
        assertTaskAssigned(applicantProcess, APPROVER_2_USERNAME);
        decide(applicantProcess, APPROVER_2, APPROVER_2_USERNAME, 1);
        assertEquals(2, processStatus(applicantProcess));

        long sameDeptLeave = createLeaveDraft(SAME_DEPT_APPLICANT, ANNUAL_TYPE_ID,
                WEEK_A_MONDAY, WEEK_A_MONDAY);
        submitLeave(sameDeptLeave, SAME_DEPT_APPLICANT, "t593-same-dept-branch")
                .andExpect(jsonPath("$.code").value(200));
        long sameDeptProcess = processIdOf(sameDeptLeave);
        decide(sameDeptProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals("branch_dept", conditionRecordBranch(sameDeptProcess));
        assertTaskAssigned(sameDeptProcess, APPROVER_2_USERNAME);
        decide(sameDeptProcess, APPROVER_2, APPROVER_2_USERNAME, 1);
        assertEquals(2, processStatus(sameDeptProcess));

        long otherDeptLeave = createLeaveDraft(OTHER_DEPT_APPLICANT, ANNUAL_TYPE_ID,
                WEEK_A_MONDAY, WEEK_A_MONDAY);
        submitLeave(otherDeptLeave, OTHER_DEPT_APPLICANT, "t593-other-dept-branch")
                .andExpect(jsonPath("$.code").value(200));
        long otherDeptProcess = processIdOf(otherDeptLeave);
        ConditionSnapshot otherSnapshot = snapshotOf(otherDeptProcess);
        assertEquals("59303", otherSnapshot.field("applicantId").orElseThrow().value());
        assertEquals("5931", otherSnapshot.field("applicantDeptId").orElseThrow().value());
        decide(otherDeptProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals("cond_1_default", conditionRecordBranch(otherDeptProcess));
        assertEquals(2, processStatus(otherDeptProcess));
        assertEquals(0L, taskService.createTaskQuery()
                .processInstanceId(instanceIdOf(otherDeptProcess)).count());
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

    private static List<String> operatorsOf(JsonNode field) {
        List<String> operators = new ArrayList<>();
        for (JsonNode operator : field.path("operators")) {
            operators.add(operator.asText());
        }
        return operators;
    }

    private static List<String> optionLabelsOf(JsonNode field) {
        List<String> labels = new ArrayList<>();
        for (JsonNode option : field.path("options")) {
            labels.add(option.path("label").asText());
        }
        return labels;
    }

    private static List<String> optionValuesOf(JsonNode field) {
        List<String> values = new ArrayList<>();
        for (JsonNode option : field.path("options")) {
            values.add(option.path("value").asText());
        }
        return values;
    }

    private static Map<String, Object> threeDayTestData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("leaveTypeId", String.valueOf(ANNUAL_TYPE_ID));
        data.put("leaveDays", "3");
        data.put("leaveHours", "24");
        return data;
    }

    private static Map<String, Object> fourDayTestData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("leaveTypeId", String.valueOf(ANNUAL_TYPE_ID));
        data.put("leaveDays", "4");
        data.put("leaveHours", "32");
        return data;
    }

    private long publishLeaveTemplate(String name, String design, Map<String, Object> simulationData)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("purpose", "BUSINESS");
        body.put("businessType", "attendance.leave");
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

        JsonNode run = simulate(versionId, APPLICANT, simulationData);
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
        publishBody.put("releaseNote", "t593发布");
        if (!warnings.isEmpty()) {
            publishBody.put("confirmedWarnings", warnings);
        }
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(publishBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = 'attendance.leave'");
        jdbcTemplate.update("INSERT INTO oa_business_template "
                + "(business_type, process_template_id, is_deleted) VALUES ('attendance.leave', ?, 0)",
                templateId);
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

    private long createLeaveDraft(long applicant, long typeId, LocalDate start, LocalDate end)
            throws Exception {
        mockMvc.perform(post("/admin/attendance/my/leave/save")
                        .header("token", tokenOf(applicant))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":" + typeId + ",\"startDate\":\"" + start
                                + "\",\"endDate\":\"" + end + "\",\"reason\":\"t593请假\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(AttendanceApplyStatus.DRAFT.code()));
        Long id = jdbcTemplate.queryForObject("SELECT MAX(id) FROM attendance_leave "
                + "WHERE applicant_id = ?", Long.class, applicant);
        assertNotNull(id);
        return id;
    }

    private ResultActions submitLeave(long id, long applicant, String key) throws Exception {
        return mockMvc.perform(post("/admin/attendance/my/leave/" + id + "/submit")
                .header("token", tokenOf(applicant))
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

    private long processIdOf(long leaveId) {
        Long id = jdbcTemplate.queryForObject("SELECT id FROM oa_process "
                + "WHERE business_type = 'attendance.leave' AND business_id = ? "
                + "ORDER BY id DESC LIMIT 1", Long.class, leaveId);
        assertNotNull(id);
        return id;
    }

    private long processCountOf(long leaveId) {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process "
                + "WHERE business_type = 'attendance.leave' AND business_id = ?", Long.class, leaveId);
        return count == null ? 0L : count;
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

    private void assertLeaveStatus(long id, int expected) {
        assertEquals(expected, jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_leave WHERE id = ?", Integer.class, id));
    }

    private String tokenOf(long userId) {
        String username = jdbcTemplate.queryForObject(
                "SELECT username FROM sys_user WHERE id = ?", String.class, userId);
        return authTokens.token(userId, username);
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
    }

    private void insertUser(long id, String username, String name, Long deptId) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, dept_id, "
                + "is_deleted) VALUES (?, ?, '', ?, 1, ?, 0)", id, username, name, deptId);
    }

    private void insertMember(long userId) {
        jdbcTemplate.update("INSERT INTO attendance_group_member (group_id, user_id, "
                + "create_time, update_time) VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                GROUP_ID, userId);
    }

    private void insertLeaveType(long id, String name, int status, int sortNo) {
        jdbcTemplate.update("INSERT INTO attendance_leave_type (id, name, balance_required, "
                + "overtime_credit, status, sort_no, remark, create_time, update_time, is_deleted) "
                + "VALUES (?, ?, 0, 0, ?, ?, '', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                id, name, status, sortNo);
    }

    private void insertHoliday(LocalDate date, String name, int dayType) {
        jdbcTemplate.update("INSERT INTO attendance_holiday (holiday_date, name, day_type, "
                + "create_time, update_time) VALUES (?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                date, name, dayType);
    }

    private void resetFixtures() {
        jdbcTemplate.update("DELETE FROM oa_process_condition_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'attendance.leave')");
        jdbcTemplate.update("DELETE FROM oa_process_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'attendance.leave')");
        jdbcTemplate.update("DELETE FROM oa_process_cc WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'attendance.leave')");
        jdbcTemplate.update("DELETE FROM oa_process_add_sign_task WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'attendance.leave')");
        jdbcTemplate.update("DELETE FROM oa_process WHERE business_type = 'attendance.leave'");
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = 'attendance.leave'");
        jdbcTemplate.update("DELETE FROM attendance_leave_ledger WHERE user_id BETWEEN 59300 AND 59399");
        jdbcTemplate.update("DELETE FROM attendance_leave WHERE applicant_id BETWEEN 59300 AND 59399");
        jdbcTemplate.update("DELETE FROM attendance_group_member WHERE user_id BETWEEN 59300 AND 59399");
        jdbcTemplate.update("DELETE FROM attendance_group WHERE id = ?", GROUP_ID);
        jdbcTemplate.update("DELETE FROM attendance_shift WHERE id = ?", SHIFT_ID);
        jdbcTemplate.update("DELETE FROM attendance_holiday WHERE name LIKE 't593%'");
        jdbcTemplate.update("DELETE FROM attendance_leave_type WHERE id BETWEEN 59300 AND 59399");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id BETWEEN 59300 AND 59399");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id BETWEEN 59300 AND 59399");
    }
}
