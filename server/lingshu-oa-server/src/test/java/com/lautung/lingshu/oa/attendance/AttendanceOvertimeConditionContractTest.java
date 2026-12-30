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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 加班按加班日期、定稿时长与日类型分流的合同（#594，ADR 0091/0092/0094）：
 * <ul>
 *   <li>条件字段目录声明申请人、申请部门、加班日期、加班时长与日类型（工作日/休息日/休假日/补班日），
 *       事由不进入目录也不被模拟测试数据接受；</li>
 *   <li>模拟与真实 Flowable 在普通休息日与补班日命中同一分支、同一审批人，判断记录可对照；</li>
 *   <li>时长取服务端提交时定稿落库的同日小时数（客户端多报无效），受理时冻结进条件快照；</li>
 *   <li>在途期间调整节假日日历不改变已冻结路径；撤回重提按当前日历与改后时刻重新定稿，
 *       同键重试不重复发起。</li>
 * </ul>
 *
 * <p>夹具统一 t594 前缀；日期使用固定周（2026-12-07 周一起），避免依赖运行日。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_attendance_overtime_condition;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class AttendanceOvertimeConditionContractTest {

    private static final long APPLICANT = 59401L;
    private static final long UNGROUPED_APPLICANT = 59404L;
    private static final long APPROVER_1 = 59411L;
    private static final long APPROVER_2 = 59412L;

    private static final long DEPT_ID = 5940L;
    private static final long SHIFT_ID = 5941L;
    private static final long GROUP_ID = 5941L;

    private static final String APPLICANT_USERNAME = "t594-applicant";
    private static final String UNGROUPED_USERNAME = "t594-ungrouped";
    private static final String APPROVER_1_USERNAME = "t594-approver1";
    private static final String APPROVER_2_USERNAME = "t594-approver2";

    /** 2026-12-07 周一：普通工作日。 */
    private static final LocalDate WORKDAY = LocalDate.of(2026, 12, 7);
    /** 2026-12-12 周六：普通休息日，主用例里设为补班日。 */
    private static final LocalDate MAKEUP_SATURDAY = LocalDate.of(2026, 12, 12);
    /** 2026-12-13 周日：普通休息日。 */
    private static final LocalDate REST_SUNDAY = LocalDate.of(2026, 12, 13);
    /** 2026-12-19 周六：在途调整日历用例。 */
    private static final LocalDate WEEK_B_SATURDAY = LocalDate.of(2026, 12, 19);
    /** 2027-01-09 周六：撤回重提用例。 */
    private static final LocalDate WEEK_C_SATURDAY = LocalDate.of(2027, 1, 9);
    /** 2026-12-31 与 2027-01-01：日期条件阈值两侧。 */
    private static final LocalDate DATE_BEFORE = LocalDate.of(2026, 12, 31);
    private static final LocalDate DATE_AFTER = LocalDate.of(2027, 1, 1);

    private static final String ROUTING_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"USER","targetId":59411}},
              {"id":"cond_1","type":"CONDITION","name":"加班分流",
               "branches":[
                 {"id":"branch_rest","name":"休息日超 4 小时加审",
                  "groups":[{"conditions":[
                    {"field":"dayType","operator":"EQ","value":"REST"},
                    {"field":"overtimeHours","operator":"GT","value":"4"}
                  ]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"休息日加审",
                            "approver":{"sourceType":"USER","targetId":59412}}]},
                 {"id":"branch_makeup","name":"补班日加审",
                  "groups":[{"conditions":[
                    {"field":"dayType","operator":"EQ","value":"MAKEUP"}
                  ]}],
                  "nodes":[{"id":"node_3","type":"APPROVAL","name":"补班日加审",
                            "approver":{"sourceType":"USER","targetId":59412}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
            ]}
            """;

    private static final String DATE_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"USER","targetId":59411}},
              {"id":"cond_1","type":"CONDITION","name":"加班日期分流",
               "branches":[
                 {"id":"branch_after","name":"年末后加审",
                  "groups":[{"conditions":[
                    {"field":"overtimeDate","operator":"AFTER","value":"2026-12-31"}
                  ]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"跨年加审",
                            "approver":{"sourceType":"USER","targetId":59412}}]}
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
        insertUser(APPLICANT, APPLICANT_USERNAME, "t594申请人", DEPT_ID);
        insertUser(UNGROUPED_APPLICANT, UNGROUPED_USERNAME, "t594未入组", DEPT_ID);
        insertUser(APPROVER_1, APPROVER_1_USERNAME, "t594部门审批人", DEPT_ID);
        insertUser(APPROVER_2, APPROVER_2_USERNAME, "t594加班加审人", DEPT_ID);

        jdbcTemplate.update("INSERT INTO attendance_shift (id, name, start_time, end_time, "
                + "lunch_start, lunch_end, grace_minutes, create_time, update_time, is_deleted) "
                + "VALUES (?, 't594标准班', '09:00:00', '18:00:00', '12:00:00', '13:00:00', "
                + "0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)", SHIFT_ID);
        jdbcTemplate.update("INSERT INTO attendance_group (id, name, shift_id, workdays, remark, "
                + "create_time, update_time, is_deleted) "
                + "VALUES (?, 't594考勤组', ?, '1,2,3,4,5', '', CURRENT_TIMESTAMP, "
                + "CURRENT_TIMESTAMP, 0)", GROUP_ID, SHIFT_ID);
        insertMember(APPLICANT);
    }

    @AfterEach
    void cleanFixtures() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        resetFixtures();
    }

    @Test
    void conditionFieldCatalogDeclaresOvertimeFieldsWithoutReason() throws Exception {
        JsonNode fields = conditionFields("attendance.overtime");
        assertEquals(5, fields.size(), fields.toString());
        assertEquals("applicantId", fields.get(0).path("field").asText());
        assertEquals("申请人", fields.get(0).path("label").asText());
        assertEquals("USER", fields.get(0).path("type").asText());
        assertEquals(List.of("IN", "NOT_IN"), operatorsOf(fields.get(0)));
        assertEquals("applicantDeptId", fields.get(1).path("field").asText());
        assertEquals("申请部门", fields.get(1).path("label").asText());
        assertEquals("DEPT", fields.get(1).path("type").asText());
        assertEquals(List.of("IN", "NOT_IN"), operatorsOf(fields.get(1)));
        assertEquals("overtimeDate", fields.get(2).path("field").asText());
        assertEquals("加班日期", fields.get(2).path("label").asText());
        assertEquals("DATE", fields.get(2).path("type").asText());
        assertEquals(List.of("BEFORE", "AFTER", "BETWEEN"), operatorsOf(fields.get(2)));
        assertEquals("overtimeHours", fields.get(3).path("field").asText());
        assertEquals("加班时长", fields.get(3).path("label").asText());
        assertEquals("NUMBER", fields.get(3).path("type").asText());
        assertEquals(List.of("GT", "GTE", "EQ", "NE", "LT", "LTE", "BETWEEN"),
                operatorsOf(fields.get(3)));
        assertEquals("dayType", fields.get(4).path("field").asText());
        assertEquals("日类型", fields.get(4).path("label").asText());
        assertEquals("OPTION", fields.get(4).path("type").asText());
        assertEquals(List.of("EQ", "NE", "ONE_OF"), operatorsOf(fields.get(4)));
        assertEquals(List.of("工作日", "休息日", "休假日", "补班日"),
                optionLabelsOf(fields.get(4)));
        assertEquals(List.of("WORKDAY", "REST", "HOLIDAY", "MAKEUP"),
                optionValuesOf(fields.get(4)));
        assertFalse(hasFieldOrLabel(fields, "reason", "事由"), fields.toString());
    }

    @Test
    void restDayAndMakeupDaySimulationMatchesRealFlowablePathByFinalizedHours() throws Exception {
        insertHoliday(MAKEUP_SATURDAY, "t594补班日", 2);
        long versionId = publishOvertimeTemplate("t594加班分流", ROUTING_DESIGN,
                overtimeTestData("REST", "4.5", REST_SUNDAY));

        // 模拟：休息日 4.00 小时不超阈值走默认，4.50 小时命中休息日加审；补班日命中补班日加审；
        // 普通工作日走默认。
        JsonNode restFour = simulate(versionId, APPLICANT,
                overtimeTestData("REST", "4", REST_SUNDAY));
        assertTrue(restFour.path("success").asBoolean(), restFour.toString());
        assertEquals("cond_1_default", selectedBranch(restFour));
        assertEquals(List.of("node_1", "cond_1"), stepNodeIds(restFour));

        JsonNode restFourHalf = simulate(versionId, APPLICANT,
                overtimeTestData("REST", "4.5", REST_SUNDAY));
        assertTrue(restFourHalf.path("success").asBoolean(), restFourHalf.toString());
        assertEquals("branch_rest", selectedBranch(restFourHalf));
        assertEquals(List.of("node_1", "cond_1", "node_2"), stepNodeIds(restFourHalf));

        JsonNode makeupFour = simulate(versionId, APPLICANT,
                overtimeTestData("MAKEUP", "4", MAKEUP_SATURDAY));
        assertTrue(makeupFour.path("success").asBoolean(), makeupFour.toString());
        assertEquals("branch_makeup", selectedBranch(makeupFour));
        assertEquals(List.of("node_1", "cond_1", "node_3"), stepNodeIds(makeupFour));

        JsonNode workday = simulate(versionId, APPLICANT,
                overtimeTestData("WORKDAY", "8", WORKDAY));
        assertTrue(workday.path("success").asBoolean(), workday.toString());
        assertEquals("cond_1_default", selectedBranch(workday));

        // 事由不进入条件字段目录：模拟手填测试数据带 reason 被明确拒绝。
        Map<String, Object> withReason = overtimeTestData("REST", "4.5", REST_SUNDAY);
        withReason.put("reason", "t594试图用事由分流");
        JsonNode rejected = simulate(versionId, APPLICANT, withReason);
        assertFalse(rejected.path("success").asBoolean(), rejected.toString());
        assertEquals("测试字段[reason]不在条件字段目录中", rejected.path("error").asText());

        // 真实休息日 4.00 小时：定稿 4.00，冻结进快照，默认分支直接通过。
        long restFourDraft = createOvertimeDraft(APPLICANT, REST_SUNDAY, "09:00:00", "13:00:00",
                true);
        submitOvertime(restFourDraft, APPLICANT, "t594-rest-4")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(4.0))
                .andExpect(jsonPath("$.data.status").value(AttendanceApplyStatus.SUBMITTED.code()));
        long restFourProcess = processIdOf(restFourDraft);
        ConditionSnapshot restFourSnapshot = snapshotOf(restFourProcess);
        assertEquals("4.00", restFourSnapshot.field("overtimeHours").orElseThrow().value());
        assertEquals(REST_SUNDAY.toString(),
                restFourSnapshot.field("overtimeDate").orElseThrow().value());
        assertEquals("REST", restFourSnapshot.field("dayType").orElseThrow().value());
        assertEquals(String.valueOf(APPLICANT),
                restFourSnapshot.field("applicantId").orElseThrow().value());
        assertEquals(String.valueOf(DEPT_ID),
                restFourSnapshot.field("applicantDeptId").orElseThrow().value());
        decide(restFourProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals(2, processStatus(restFourProcess));
        assertEquals(selectedBranch(restFour), conditionRecordBranch(restFourProcess));
        assertEquals(0L, taskService.createTaskQuery()
                .processInstanceId(instanceIdOf(restFourProcess)).count());

        // 真实休息日 4.50 小时：命中休息日加审，增加第二道审批。
        long restFourHalfDraft = createOvertimeDraft(APPLICANT, REST_SUNDAY, "09:00:00",
                "13:30:00", false);
        submitOvertime(restFourHalfDraft, APPLICANT, "t594-rest-4-5")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(4.5));
        long restFourHalfProcess = processIdOf(restFourHalfDraft);
        ConditionSnapshot restFourHalfSnapshot = snapshotOf(restFourHalfProcess);
        assertEquals("4.50", restFourHalfSnapshot.field("overtimeHours").orElseThrow().value());
        assertEquals("REST", restFourHalfSnapshot.field("dayType").orElseThrow().value());
        decide(restFourHalfProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals(1, processStatus(restFourHalfProcess));
        assertEquals(selectedBranch(restFourHalf), conditionRecordBranch(restFourHalfProcess));
        assertTaskAssigned(restFourHalfProcess, APPROVER_2_USERNAME);
        decide(restFourHalfProcess, APPROVER_2, APPROVER_2_USERNAME, 1);
        assertEquals(2, processStatus(restFourHalfProcess));

        // 真实补班日 4.00 小时：周六补班按补班日走补班日加审，而不是休息日默认分支。
        long makeupDraft = createOvertimeDraft(APPLICANT, MAKEUP_SATURDAY, "09:00:00",
                "13:00:00", false);
        submitOvertime(makeupDraft, APPLICANT, "t594-makeup-4")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(4.0));
        long makeupProcess = processIdOf(makeupDraft);
        ConditionSnapshot makeupSnapshot = snapshotOf(makeupProcess);
        assertEquals("4.00", makeupSnapshot.field("overtimeHours").orElseThrow().value());
        assertEquals("MAKEUP", makeupSnapshot.field("dayType").orElseThrow().value());
        decide(makeupProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals(1, processStatus(makeupProcess));
        assertEquals(selectedBranch(makeupFour), conditionRecordBranch(makeupProcess));
        assertTaskAssigned(makeupProcess, APPROVER_2_USERNAME);
        decide(makeupProcess, APPROVER_2, APPROVER_2_USERNAME, 1);
        assertEquals(2, processStatus(makeupProcess));

        // 真实普通工作日 8.00 小时：走默认分支。
        long workdayDraft = createOvertimeDraft(APPLICANT, WORKDAY, "09:00:00", "17:00:00",
                false);
        submitOvertime(workdayDraft, APPLICANT, "t594-workday-8")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(8.0));
        long workdayProcess = processIdOf(workdayDraft);
        ConditionSnapshot workdaySnapshot = snapshotOf(workdayProcess);
        assertEquals("8.00", workdaySnapshot.field("overtimeHours").orElseThrow().value());
        assertEquals("WORKDAY", workdaySnapshot.field("dayType").orElseThrow().value());
        decide(workdayProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals(2, processStatus(workdayProcess));
        assertEquals(selectedBranch(workday), conditionRecordBranch(workdayProcess));
    }

    @Test
    void dateConditionRoutesSimulationAndRealPathByServerOvertimeDate() throws Exception {
        long versionId = publishOvertimeTemplate("t594日期分流", DATE_DESIGN,
                overtimeTestData("WORKDAY", "4", DATE_AFTER));

        JsonNode onThreshold = simulate(versionId, APPLICANT,
                overtimeTestData("WORKDAY", "4", DATE_BEFORE));
        assertTrue(onThreshold.path("success").asBoolean(), onThreshold.toString());
        assertEquals("cond_1_default", selectedBranch(onThreshold));

        JsonNode afterThreshold = simulate(versionId, APPLICANT,
                overtimeTestData("WORKDAY", "4", DATE_AFTER));
        assertTrue(afterThreshold.path("success").asBoolean(), afterThreshold.toString());
        assertEquals("branch_after", selectedBranch(afterThreshold));
        assertEquals(List.of("node_1", "cond_1", "node_2"), stepNodeIds(afterThreshold));

        long beforeDraft = createOvertimeDraft(APPLICANT, DATE_BEFORE, "09:00:00", "13:00:00",
                false);
        submitOvertime(beforeDraft, APPLICANT, "t594-date-before")
                .andExpect(jsonPath("$.code").value(200));
        long beforeProcess = processIdOf(beforeDraft);
        assertEquals(DATE_BEFORE.toString(),
                snapshotOf(beforeProcess).field("overtimeDate").orElseThrow().value());
        decide(beforeProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals(2, processStatus(beforeProcess));
        assertEquals(selectedBranch(onThreshold), conditionRecordBranch(beforeProcess));

        long afterDraft = createOvertimeDraft(APPLICANT, DATE_AFTER, "09:00:00", "13:00:00",
                false);
        submitOvertime(afterDraft, APPLICANT, "t594-date-after")
                .andExpect(jsonPath("$.code").value(200));
        long afterProcess = processIdOf(afterDraft);
        assertEquals(DATE_AFTER.toString(),
                snapshotOf(afterProcess).field("overtimeDate").orElseThrow().value());
        decide(afterProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals(1, processStatus(afterProcess));
        assertEquals(selectedBranch(afterThreshold), conditionRecordBranch(afterProcess));
        assertTaskAssigned(afterProcess, APPROVER_2_USERNAME);
        decide(afterProcess, APPROVER_2, APPROVER_2_USERNAME, 1);
        assertEquals(2, processStatus(afterProcess));
    }

    @Test
    void calendarChangeAfterStartDoesNotAlterInFlightPath() throws Exception {
        long versionId = publishOvertimeTemplate("t594日历冻结", ROUTING_DESIGN,
                overtimeTestData("REST", "4.5", WEEK_B_SATURDAY));

        long inFlight = createOvertimeDraft(APPLICANT, WEEK_B_SATURDAY, "09:00:00", "13:30:00",
                false);
        submitOvertime(inFlight, APPLICANT, "t594-freeze")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(4.5));
        long inFlightProcess = processIdOf(inFlight);
        assertEquals("REST", snapshotOf(inFlightProcess).field("dayType").orElseThrow().value());

        // 在途期间调整日历：周六改为补班日，同一日期新提交按补班日定稿。
        insertHoliday(WEEK_B_SATURDAY, "t594调整补班日", 2);
        long afterChange = createOvertimeDraft(APPLICANT, WEEK_B_SATURDAY, "09:00:00",
                "13:30:00", false);
        submitOvertime(afterChange, APPLICANT, "t594-freeze-new")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(4.5));
        long afterChangeProcess = processIdOf(afterChange);
        ConditionSnapshot newSnapshot = snapshotOf(afterChangeProcess);
        assertEquals("MAKEUP", newSnapshot.field("dayType").orElseThrow().value());
        assertEquals("4.50", newSnapshot.field("overtimeHours").orElseThrow().value());
        decide(afterChangeProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals("branch_makeup", conditionRecordBranch(afterChangeProcess));
        assertTaskAssigned(afterChangeProcess, APPROVER_2_USERNAME);

        // 在途审批继续按受理时冻结的休息日走休息日加审分支。
        decide(inFlightProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals("branch_rest", conditionRecordBranch(inFlightProcess));
        assertTaskAssigned(inFlightProcess, APPROVER_2_USERNAME);
        assertEquals("REST", snapshotOf(inFlightProcess).field("dayType").orElseThrow().value());
    }

    @Test
    void withdrawThenResubmitReFinalizesHoursAndDayTypeWhileSameKeyReplayDoesNotReinitiate()
            throws Exception {
        publishOvertimeTemplate("t594撤回重提", ROUTING_DESIGN,
                overtimeTestData("REST", "4.5", WEEK_C_SATURDAY));

        long draft = createOvertimeDraft(APPLICANT, WEEK_C_SATURDAY, "09:00:00", "13:00:00",
                false);
        submitOvertime(draft, APPLICANT, "t594-replay-1")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(4.0));
        long firstProcess = processIdOf(draft);
        ConditionSnapshot firstSnapshot = snapshotOf(firstProcess);
        assertEquals("4.00", firstSnapshot.field("overtimeHours").orElseThrow().value());
        assertEquals("REST", firstSnapshot.field("dayType").orElseThrow().value());

        // 已有请求重试：同键返回原审批，不新增审批行、不改冻结快照。
        submitOvertime(draft, APPLICANT, "t594-replay-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.approval.processId").value(firstProcess));
        assertEquals(1L, processCountOf(draft));
        assertEquals("4.00", snapshotOf(firstProcess).field("overtimeHours").orElseThrow().value());
        assertEquals(1L, runtimeService.createProcessInstanceQuery().count());

        approval.withdraw(user(APPLICANT, APPLICANT_USERNAME), firstProcess);
        assertOvertimeStatus(draft, AttendanceApplyStatus.WITHDRAWN.code());
        assertEquals(-2, processStatus(firstProcess));

        // 撤回后调整日历并把加班改长为 5 小时：重新提交按当前日历与时刻重新定稿。
        insertHoliday(WEEK_C_SATURDAY, "t594重提补班日", 2);
        updateOvertimeDraft(draft, APPLICANT, WEEK_C_SATURDAY, "09:00:00", "14:00:00");
        submitOvertime(draft, APPLICANT, "t594-replay-2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(5.0))
                .andExpect(jsonPath("$.data.status").value(AttendanceApplyStatus.SUBMITTED.code()));
        assertEquals(2L, processCountOf(draft));
        long secondProcess = processIdOf(draft);
        assertTrue(secondProcess != firstProcess, "重新提交应生成新的审批");
        ConditionSnapshot secondSnapshot = snapshotOf(secondProcess);
        assertEquals("5.00", secondSnapshot.field("overtimeHours").orElseThrow().value());
        assertEquals("MAKEUP", secondSnapshot.field("dayType").orElseThrow().value());
        // 旧审批快照保持受理时的 4.00 小时/休息日不变。
        assertEquals("4.00", snapshotOf(firstProcess).field("overtimeHours").orElseThrow().value());
        assertEquals("REST", snapshotOf(firstProcess).field("dayType").orElseThrow().value());

        decide(secondProcess, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals("branch_makeup", conditionRecordBranch(secondProcess));
        assertTaskAssigned(secondProcess, APPROVER_2_USERNAME);
        decide(secondProcess, APPROVER_2, APPROVER_2_USERNAME, 1);
        assertEquals(2, processStatus(secondProcess));
    }

    @Test
    void ungroupedApplicantGetsNullDayTypeAndFallsToDefaultWithoutBlockingStart()
            throws Exception {
        long versionId = publishOvertimeTemplate("t594未入组", ROUTING_DESIGN,
                overtimeTestData("REST", "4.5", REST_SUNDAY));

        long draft = createOvertimeDraft(UNGROUPED_APPLICANT, REST_SUNDAY, "09:00:00",
                "13:30:00", false);
        submitOvertime(draft, UNGROUPED_APPLICANT, "t594-ungrouped")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(4.5));
        long processId = processIdOf(draft);
        ConditionSnapshot snapshot = snapshotOf(processId);
        assertTrue(snapshot.field("dayType").isPresent());
        assertNull(snapshot.field("dayType").orElseThrow().value());
        assertEquals("4.50", snapshot.field("overtimeHours").orElseThrow().value());
        decide(processId, APPROVER_1, APPROVER_1_USERNAME, 1);
        assertEquals(2, processStatus(processId));
        assertEquals("cond_1_default", conditionRecordBranch(processId));
        assertEquals(0L, taskService.createTaskQuery()
                .processInstanceId(instanceIdOf(processId)).count());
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

    private static boolean hasFieldOrLabel(JsonNode fields, String field, String label) {
        for (JsonNode item : fields) {
            if (field.equals(item.path("field").asText())
                    || label.equals(item.path("label").asText())) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Object> overtimeTestData(String dayType, String hours,
                                                        LocalDate date) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("dayType", dayType);
        data.put("overtimeHours", hours);
        data.put("overtimeDate", date.toString());
        return data;
    }

    private long publishOvertimeTemplate(String name, String design,
                                         Map<String, Object> simulationData) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("purpose", "BUSINESS");
        body.put("businessType", "attendance.overtime");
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
        publishBody.put("releaseNote", "t594发布");
        if (!warnings.isEmpty()) {
            publishBody.put("confirmedWarnings", warnings);
        }
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(publishBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = 'attendance.overtime'");
        jdbcTemplate.update("INSERT INTO oa_business_template "
                + "(business_type, process_template_id, is_deleted) "
                + "VALUES ('attendance.overtime', ?, 0)", templateId);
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

    private long createOvertimeDraft(long applicant, LocalDate date, String start, String end,
                                     boolean includeSpoofedHours) throws Exception {
        String extra = includeSpoofedHours ? ",\"hours\":99" : "";
        mockMvc.perform(post("/admin/attendance/my/overtime/save")
                        .header("token", tokenOf(applicant))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overtimeDate\":\"" + date + "\",\"startTime\":\"" + start
                                + "\",\"endTime\":\"" + end + "\",\"reason\":\"t594加班\""
                                + extra + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(AttendanceApplyStatus.DRAFT.code()));
        Long id = jdbcTemplate.queryForObject("SELECT MAX(id) FROM attendance_overtime "
                + "WHERE applicant_id = ?", Long.class, applicant);
        assertNotNull(id);
        return id;
    }

    private void updateOvertimeDraft(long id, long applicant, LocalDate date, String start,
                                     String end) throws Exception {
        mockMvc.perform(put("/admin/attendance/my/overtime/update")
                        .header("token", tokenOf(applicant))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + id + ",\"overtimeDate\":\"" + date
                                + "\",\"startTime\":\"" + start + "\",\"endTime\":\"" + end
                                + "\",\"reason\":\"t594改长\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private ResultActions submitOvertime(long id, long applicant, String key) throws Exception {
        return mockMvc.perform(post("/admin/attendance/my/overtime/" + id + "/submit")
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

    private long processIdOf(long overtimeId) {
        Long id = jdbcTemplate.queryForObject("SELECT id FROM oa_process "
                + "WHERE business_type = 'attendance.overtime' AND business_id = ? "
                + "ORDER BY id DESC LIMIT 1", Long.class, overtimeId);
        assertNotNull(id);
        return id;
    }

    private long processCountOf(long overtimeId) {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process "
                + "WHERE business_type = 'attendance.overtime' AND business_id = ?",
                Long.class, overtimeId);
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

    private void assertOvertimeStatus(long id, int expected) {
        assertEquals(expected, jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_overtime WHERE id = ?", Integer.class, id));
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

    private void insertHoliday(LocalDate date, String name, int dayType) {
        jdbcTemplate.update("INSERT INTO attendance_holiday (holiday_date, name, day_type, "
                + "create_time, update_time) VALUES (?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                date, name, dayType);
    }

    private void resetFixtures() {
        jdbcTemplate.update("DELETE FROM oa_process_condition_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'attendance.overtime')");
        jdbcTemplate.update("DELETE FROM oa_process_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'attendance.overtime')");
        jdbcTemplate.update("DELETE FROM oa_process_cc WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'attendance.overtime')");
        jdbcTemplate.update("DELETE FROM oa_process_add_sign_task WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'attendance.overtime')");
        jdbcTemplate.update("DELETE FROM oa_process WHERE business_type = 'attendance.overtime'");
        jdbcTemplate.update("DELETE FROM oa_business_template "
                + "WHERE business_type = 'attendance.overtime'");
        jdbcTemplate.update("DELETE FROM attendance_leave_ledger WHERE user_id BETWEEN 59400 AND 59499");
        jdbcTemplate.update("DELETE FROM attendance_overtime WHERE applicant_id BETWEEN 59400 AND 59499");
        jdbcTemplate.update("DELETE FROM attendance_group_member WHERE user_id BETWEEN 59400 AND 59499");
        jdbcTemplate.update("DELETE FROM attendance_group WHERE id = ?", GROUP_ID);
        jdbcTemplate.update("DELETE FROM attendance_shift WHERE id = ?", SHIFT_ID);
        jdbcTemplate.update("DELETE FROM attendance_holiday WHERE name LIKE 't594%'");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id BETWEEN 59400 AND 59499");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id BETWEEN 59400 AND 59499");
        jdbcTemplate.update("UPDATE attendance_leave_type SET status = 1 "
                + "WHERE overtime_credit = 1 AND name = '调休'");
    }
}
