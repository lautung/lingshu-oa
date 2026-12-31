package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.timeout.ProcessTimeoutAutoUrgeRunner;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessTaskVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批二期 P5a（#603）逐任务超时标记与自动催办合同。
 *
 * <p>覆盖：节点时限随设计定义保存并冻结进 sidecar；任务收到时间按自然小时计时（并行与会签
 * 逐任务）；到期在待办与详情标记超时，未超时分支不显示标记；到期首次催办后每 24 小时最多
 * 自动催办一次、只提醒仍未完成且已超时的任务、双实例并发扫描只生效一次；手动整单催办与
 * 自动催办区分来源（URGE / AUTO_URGE）；周末到期不折算工作日。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "lingshu.oa.process-definition-dir=target/test-process-definitions",
        "lingshu.oa.process.timeout-urge.interval-ms=3600000"
})
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class TimeoutAutoUrgeContractTest {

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
    private ApprovalListReader approvalListReader;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private TaskService taskService;

    @Autowired
    private ProcessTimeoutAutoUrgeRunner timeoutAutoUrgeRunner;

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
        jdbcTemplate.update("DELETE FROM oa_process_task_timeout");
    }

    @Test
    void publishedSidecarFreezesTimeLimitAndTasksGetPerTaskTimeoutRows() throws Exception {
        long templateId = publishVisual("并行逐任务超时", parallelDesign());

        // 发布产物冻结节点时限；未配置时限的节点不写字段。
        String sidecar = artifactEntry(templateId, "oa-approvers.json");
        assertEquals(12, (int) JsonPath.<Integer>read(sidecar, "$.rules[0].timeLimitHours"));
        assertEquals(24, (int) JsonPath.<Integer>read(sidecar, "$.rules[1].timeLimitHours"));

        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();

        // 并行路径两个任务各自一行计时，到期时刻 = 任务收到时间 + 自然小时数。
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT task_id, node_key, time_limit_hours, due_at FROM oa_process_task_timeout "
                        + "WHERE process_id = ? ORDER BY time_limit_hours", processId);
        assertEquals(2, rows.size());
        Task zhangsanTask = taskOf("zhangsan");
        Task lisiTask = taskOf("lisi");
        assertEquals(zhangsanTask.getId(), taskIdOf(rows.get(0)));
        assertEquals("node_1", rows.get(0).get("node_key"));
        assertEquals(12, ((Number) rows.get(0).get("time_limit_hours")).intValue());
        assertTrue(Math.abs(zhangsanTask.getCreateTime().getTime() + 12 * 3_600_000L
                        - dueMillis(rows.get(0))) <= 1_000L,
                "自然时长按收到时间精确相加");
        assertEquals(lisiTask.getId(), taskIdOf(rows.get(1)));
        assertEquals("node_2", rows.get(1).get("node_key"));
        assertEquals(24, ((Number) rows.get(1).get("time_limit_hours")).intValue());
        assertTrue(Math.abs(lisiTask.getCreateTime().getTime() + 24 * 3_600_000L
                        - dueMillis(rows.get(1))) <= 1_000L);

        // 只把张三的任务置为已到期：超时分支显示标记，未超时分支不显示。
        jdbcTemplate.update("UPDATE oa_process_task_timeout SET due_at = ? WHERE task_id = ?",
                java.sql.Timestamp.from(java.time.Instant.parse("2020-01-01T00:00:00Z")),
                zhangsanTask.getId());
        jdbcTemplate.update("UPDATE oa_process_task_timeout SET due_at = ? WHERE task_id = ?",
                java.sql.Timestamp.from(java.time.Instant.parse("2099-01-01T00:00:00Z")),
                lisiTask.getId());

        ProcessVo zhangsanRow = pendingOf(zhangsan()).get(0);
        assertTrue(zhangsanRow.getOverdue());
        ProcessTaskVo zhangsanTaskVo = zhangsanRow.getPendingTasks().get(0);
        assertEquals(zhangsanTask.getId(), zhangsanTaskVo.getTaskId());
        assertTrue(zhangsanTaskVo.getOverdue());

        ProcessVo lisiRow = pendingOf(lisi()).get(0);
        assertFalse(lisiRow.getOverdue(), "未超时分支不显示超时标记");
        assertFalse(lisiRow.getPendingTasks().get(0).getOverdue());
        ProcessVo lisiDetailRow = approvalListReader.pendingRow(lisi(), processOf(processId));
        assertFalse(lisiDetailRow.getOverdue());
        assertFalse(lisiDetailRow.getPendingTasks().get(0).getOverdue());
    }

    @Test
    void countersignTimesEachTaskIndependentlyWithoutMarkingOtherBranches() throws Exception {
        long templateId = publishVisual("会签逐任务超时", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"全员会签",
                   "approver":{"sourceType":"ROLE","targetId":821},
                   "approvalMode":"COUNTERSIGN","timeLimitHours":12}
                ]}
                """);

        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT task_id, node_key, time_limit_hours FROM oa_process_task_timeout "
                        + "WHERE process_id = ? ORDER BY task_id", processId);
        assertEquals(2, rows.size(), "会签每个实例独立计时");
        assertEquals("node_1", rows.get(0).get("node_key"));
        assertEquals("node_1", rows.get(1).get("node_key"));

        Task zhangsanTask = taskOf("zhangsan");
        Task lisiTask = taskOf("lisi");
        jdbcTemplate.update("UPDATE oa_process_task_timeout SET due_at = ? WHERE task_id = ?",
                java.sql.Timestamp.from(java.time.Instant.parse("2020-01-01T00:00:00Z")),
                zhangsanTask.getId());
        jdbcTemplate.update("UPDATE oa_process_task_timeout SET due_at = ? WHERE task_id = ?",
                java.sql.Timestamp.from(java.time.Instant.parse("2099-01-01T00:00:00Z")),
                lisiTask.getId());

        assertTrue(pendingOf(zhangsan()).get(0).getOverdue());
        assertFalse(pendingOf(lisi()).get(0).getOverdue(), "同会签节点未超时任务不显示标记");
    }

    @Test
    void nodeWithoutTimeLimitDoesNotCreateTimeoutRowsOrOverdueMarks() throws Exception {
        long templateId = publishVisual("不限时节点", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        String sidecar = artifactEntry(templateId, "oa-approvers.json");
        assertFalse(sidecar.contains("timeLimitHours"), "默认不限时不写入 sidecar 字段");

        approval.startUp(alice(), form(templateId));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_task_timeout"));
        assertFalse(pendingOf(zhangsan()).get(0).getOverdue());
    }

    @Test
    void dualInstanceScanWritesAutoUrgeOnceOnlyForOverduePendingTask() throws Exception {
        long templateId = publishVisual("超时自动催办并发", parallelDesign());
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        Task zhangsanTask = taskOf("zhangsan");
        Task lisiTask = taskOf("lisi");
        String descriptionBefore = jdbcTemplate.queryForObject(
                "SELECT description FROM oa_process WHERE id = ?", String.class, processId);
        Date now = new Date();
        Date overdueAt = new Date(now.getTime() - 3_600_000L);
        Date futureAt = new Date(now.getTime() + 30 * 3_600_000L);
        jdbcTemplate.update("UPDATE oa_process_task_timeout SET due_at = ? WHERE task_id = ?",
                new java.sql.Timestamp(overdueAt.getTime()), zhangsanTask.getId());
        jdbcTemplate.update("UPDATE oa_process_task_timeout SET due_at = ? WHERE task_id = ?",
                new java.sql.Timestamp(futureAt.getTime()), lisiTask.getId());

        // 模拟两个实例同时扫描同一到期任务：数据库条件更新保证只写一次。
        int urged = scanConcurrently(now);

        assertEquals(1, urged, "双实例并发扫描只有一次生效");
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'AUTO_URGE'", processId));
        Map<String, Object> autoUrge = jdbcTemplate.queryForMap(
                "SELECT description, status, target_user_name, operate_user, operate_user_id "
                        + "FROM oa_process_record WHERE process_id = ? AND action_type = 'AUTO_URGE'",
                processId);
        assertEquals("超时自动催办", autoUrge.get("description"));
        assertEquals(审批中, ((Number) autoUrge.get("status")).intValue());
        assertEquals("张三", autoUrge.get("target_user_name"), "只提醒已超时任务的处理人，不带未超时分支");
        assertEquals("系统", autoUrge.get("operate_user"));
        assertNull(autoUrge.get("operate_user_id"));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'URGE'", processId));

        // 不改审批状态与等待文案；超时分支带自动催办标记，未超时分支不显示任何催办/超时标记。
        ProcessVo startedRow = approvalListReader.pending(new Page<>(1, 10), zhangsan()).getRecords().get(0);
        assertEquals(审批中, processStatus(processId));
        assertEquals(descriptionBefore, jdbcTemplate.queryForObject(
                "SELECT description FROM oa_process WHERE id = ?", String.class, processId));
        assertTrue(startedRow.getOverdue());
        assertTrue(startedRow.getAutoUrged());
        assertTrue(startedRow.getPendingTasks().get(0).getAutoUrged());
        ProcessVo lisiRow = pendingOf(lisi()).get(0);
        assertFalse(lisiRow.getOverdue());
        assertFalse(lisiRow.getAutoUrged());
        assertFalse(lisiRow.getPendingTasks().get(0).getAutoUrged());

        // 手动整单催办保留 24 小时规则且来源可区分：自动催办后仍可手动催办一次，再催办被拒。
        approval.urge(alice(), processId);
        Map<String, Object> manual = jdbcTemplate.queryForMap(
                "SELECT description, target_user_name, operate_user_id FROM oa_process_record "
                        + "WHERE process_id = ? AND action_type = 'URGE'", processId);
        assertEquals("已催办", manual.get("description"));
        assertEquals("张三、李四", manual.get("target_user_name"));
        assertEquals(2L, ((Number) manual.get("operate_user_id")).longValue());
        BusinessException cooldown = assertThrows(BusinessException.class,
                () -> approval.urge(alice(), processId));
        assertEquals(201, cooldown.getCode());
        assertEquals("24 小时内已催办过，请稍后再试", cooldown.getMessage());
    }

    private static final int 审批中 = 1;

    @Test
    void autoUrgeRunsAtMostOncePer24HoursPerTask() throws Exception {
        long templateId = publishVisual("超时二十四小时限频", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"USER","targetId":3},"timeLimitHours":12}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        Task task = taskOf("zhangsan");
        Date now = new Date();
        jdbcTemplate.update("UPDATE oa_process_task_timeout SET due_at = ? WHERE task_id = ?",
                new java.sql.Timestamp(now.getTime() - 3_600_000L), task.getId());

        assertEquals(1, timeoutAutoUrgeRunner.executeDue(now), "首次到期立即催办");
        assertEquals(0, timeoutAutoUrgeRunner.executeDue(new Date(now.getTime() + 23 * 3_600_000L)),
                "未满 24 小时不再自动催办");
        assertEquals(0, timeoutAutoUrgeRunner.executeDue(new Date(now.getTime() + 24 * 3_600_000L - 1_000L)),
                "差 1 秒仍不满 24 小时");
        assertEquals(1, timeoutAutoUrgeRunner.executeDue(new Date(now.getTime() + 24 * 3_600_000L + 1_000L)),
                "满 24 小时后允许下一次自动催办");
        assertEquals(2L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'AUTO_URGE'", processId));
    }

    @Test
    void autoUrgeRemindsOnlyStillPendingOverdueTaskAfterCountersignMemberCompletes() throws Exception {
        long templateId = publishVisual("会签超时仅催未完成", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"全员会签",
                   "approver":{"sourceType":"ROLE","targetId":821},
                   "approvalMode":"COUNTERSIGN","timeLimitHours":12}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        Date now = new Date();
        Date overdueAt = new Date(now.getTime() - 3_600_000L);
        jdbcTemplate.update("UPDATE oa_process_task_timeout SET due_at = ? WHERE process_id = ?",
                new java.sql.Timestamp(overdueAt.getTime()), processId);

        // 张三先完成本人任务（会签尚未结束）：他的超时计时关闭，只提醒仍未完成的李四。
        ProcessVo zhangsanRow = pendingOf(zhangsan()).get(0);
        approve(zhangsan(), zhangsanRow);
        assertEquals(1, timeoutAutoUrgeRunner.executeDue(now));
        Map<String, Object> autoUrge = jdbcTemplate.queryForMap(
                "SELECT target_user_name FROM oa_process_record "
                        + "WHERE process_id = ? AND action_type = 'AUTO_URGE'", processId);
        assertEquals("李四", autoUrge.get("target_user_name"));
        assertTrue(jdbcTemplate.queryForObject(
                "SELECT closed_at IS NOT NULL FROM oa_process_task_timeout WHERE task_id = ?",
                Boolean.class, zhangsanRow.getTaskId()), "已完成任务的计时行被关闭，不再提醒");
        assertTrue(pendingOf(lisi()).get(0).getAutoUrged());
        assertEquals(0, timeoutAutoUrgeRunner.executeDue(new Date(now.getTime() + 60_000L)),
                "同一窗口内再次扫描不再催办");
    }

    @Test
    void weekendDueTaskIsUrgedWithoutWorkingDayShift() throws Exception {
        long templateId = publishVisual("周末到期自然时长", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"周末审批",
                   "approver":{"sourceType":"USER","targetId":3},"timeLimitHours":48}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        Task task = taskOf("zhangsan");
        // 周五 10:00 + 48 自然小时 = 周日 10:00；调度在周日运行必须照常催办。
        Date friday = Date.from(java.time.Instant.parse("2026-01-02T10:00:00Z"));
        Date sunday = Date.from(java.time.Instant.parse("2026-01-04T10:00:00Z"));
        jdbcTemplate.update("UPDATE oa_process_task_timeout SET due_at = ? WHERE task_id = ?",
                new java.sql.Timestamp(sunday.getTime()), task.getId());

        assertEquals(0, timeoutAutoUrgeRunner.executeDue(
                new Date(sunday.getTime() - 1_000L)), "未到到期时刻不催办");
        assertEquals(1, timeoutAutoUrgeRunner.executeDue(sunday), "周末到期照常自动催办");
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'AUTO_URGE'", processId));
        assertEquals(48L * 3_600_000L, sunday.getTime() - friday.getTime());
    }

    private int scanConcurrently(Date now) throws Exception {
        int instances = 2;
        ExecutorService pool = Executors.newFixedThreadPool(instances);
        try {
            CountDownLatch ready = new CountDownLatch(instances);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < instances; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("并发扫描等待超时");
                    }
                    return timeoutAutoUrgeRunner.executeDue(now);
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "并发扫描实例未就绪");
            start.countDown();
            int total = 0;
            for (Future<Integer> future : futures) {
                total += future.get(10, TimeUnit.SECONDS);
            }
            return total;
        } finally {
            pool.shutdownNow();
        }
    }

    private void approve(SysUser user, ProcessVo row) {
        ApprovalVo vo = new ApprovalVo();
        vo.setProcessId(row.getId());
        vo.setTaskId(row.getTaskId());
        vo.setStatus(1);
        approval.approve(user, vo);
    }

    private int processStatus(Long processId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        return status == null ? 0 : status;
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static String parallelDesign() {
        return """
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行",
                   "paths":[
                     {"id":"path_1","name":"财务路径","nodes":[
                       {"id":"node_1","type":"APPROVAL","name":"财务审批",
                        "approver":{"sourceType":"USER","targetId":3},"timeLimitHours":12}]},
                     {"id":"path_2","name":"行政路径","nodes":[
                       {"id":"node_2","type":"APPROVAL","name":"行政审批",
                        "approver":{"sourceType":"USER","targetId":4},"timeLimitHours":24}]}
                   ]}
                ]}
                """;
    }

    private long publishVisual(String name, String design) throws Exception {
        long templateId = saveVisual(name, design);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, templateId);
        return templateId;
    }

    private long saveVisual(String name, String design) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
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
        return jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
    }

    private String artifactEntry(long templateId, String entryName) throws IOException {
        String artifactPath = jdbcTemplate.queryForObject(
                "SELECT artifact_path FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, templateId);
        byte[] artifact = Files.readAllBytes(
                Path.of("target/test-process-definitions").toAbsolutePath().resolve(artifactPath));
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(artifact), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entryName.equals(entry.getName())) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IllegalStateException("缺少条目 " + entryName);
    }

    private Task taskOf(String username) {
        return taskService.createTaskQuery().taskAssignee(username).singleResult();
    }

    private static String taskIdOf(Map<String, Object> row) {
        return String.valueOf(row.get("task_id"));
    }

    private static long dueMillis(Map<String, Object> row) {
        Object dueAt = row.get("due_at");
        if (dueAt instanceof java.util.Date date) {
            return date.getTime();
        }
        return ((java.sql.Timestamp) dueAt).getTime();
    }

    private List<ProcessVo> pendingOf(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 10), user).getRecords();
    }

    private com.lautung.lingshu.oa.model.process.Process processOf(Long processId) {
        return jdbcTemplate.queryForObject("SELECT id, process_instance_id, status FROM oa_process WHERE id = ?",
                (rs, rowNum) -> {
                    com.lautung.lingshu.oa.model.process.Process process =
                            new com.lautung.lingshu.oa.model.process.Process();
                    process.setId(rs.getLong("id"));
                    process.setProcessInstanceId(rs.getString("process_instance_id"));
                    process.setStatus(rs.getInt("status"));
                    return process;
                }, processId);
    }

    private Long latestProcessId() {
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM oa_process", Long.class);
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    private ProcessFormVo form(long templateId) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"reason\":\"测试\"}}");
        return form;
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
    }

    private static SysUser alice() {
        return user(2L, "alice", "小艾");
    }

    private static SysUser zhangsan() {
        return user(3L, "zhangsan", "张三");
    }

    private static SysUser lisi() {
        return user(4L, "lisi", "李四");
    }

    private static SysUser user(long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }
}
