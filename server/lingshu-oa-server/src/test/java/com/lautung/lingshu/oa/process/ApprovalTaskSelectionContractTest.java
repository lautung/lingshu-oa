package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.approval.TestApprovalEngine;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.vo.process.AddSignVo;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessTaskVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import com.lautung.lingshu.oa.vo.process.TransferVo;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 按任务 ID 定位与授权合同（#597）：同一人在一张审批上承担多个并行任务时，
 * 通过/拒绝/转办/加签都必须按指定任务 ID 校验归属、当前状态与处理权限，
 * 不默认取第一项；错误组合被拒绝且其他任务及其处理人保持不变。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:lingshu_oa_task_selection_contract;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(com.lautung.lingshu.oa.support.TestApprovalEngineConfig.class)
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql"})
public class ApprovalTaskSelectionContractTest {

    private static final int 审批中 = 1;
    private static final int 已通过 = 2;

    @Autowired
    private Approval approval;

    @Autowired
    private ApprovalListReader approvalListReader;

    @Autowired
    private ApprovalTemplate approvalTemplate;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private TaskService taskService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestApprovalEngine testApprovalEngine;

    @BeforeEach
    public void deployParallelSameAssigneeTemplate() throws Exception {
        testApprovalEngine.reset();
        runtimeService.createProcessInstanceQuery().list()
                .forEach(instance -> runtimeService.deleteProcessInstance(instance.getId(), "contract-reset"));
        repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey("approvalParallelSameAssignee")
                .list()
                .forEach(definition -> repositoryService.deleteDeployment(definition.getDeploymentId(), true));
        jdbcTemplate.update("UPDATE oa_process_template SET status = 0 WHERE id = 1");
        ProcessTemplate template = approvalTemplate.read(1L);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", "approvalParallelSameAssignee.zip", "application/zip", parallelSameAssigneeZip()));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
    }


    @Test
    public void sameUserDualTasksAreListedSelectableAndProcessedSeparately() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");

        Approval.StartOutcome started = approval.startUp(alice, publishedLeaveForm());
        Long processId = started.processId();
        String firstTaskId = taskIdByKey(started.processInstanceId(), "first");
        String secondTaskId = taskIdByKey(started.processInstanceId(), "second");

        // 待办列表：每人每审批一行，但行内携带全部待处理任务供明确选择（不默认只展示第一项）。
        assertEquals(1, pending(zhangsan).getTotal());
        ProcessVo row = pending(zhangsan).getRecords().get(0);
        assertEquals(2, row.getPendingTasks().size());
        assertEquals(Set.of(firstTaskId, secondTaskId), row.getPendingTasks().stream()
                .map(ProcessTaskVo::getTaskId).collect(Collectors.toSet()));
        assertEquals(Set.of("一审", "二审"), row.getPendingTasks().stream()
                .map(ProcessTaskVo::getTaskName).collect(Collectors.toSet()));
        assertTrue(row.getPendingTasks().stream()
                .allMatch(task -> "APPROVE".equals(task.getActionKind())
                        && Boolean.FALSE.equals(task.getSuspended())));

        // 详情：pendingRow 携带同一任务清单。
        ProcessVo detailRow = (ProcessVo) approval.show(zhangsan, processId).get("pendingRow");
        assertEquals(2, detailRow.getPendingTasks().size());
        assertEquals(Set.of(firstTaskId, secondTaskId), detailRow.getPendingTasks().stream()
                .map(ProcessTaskVo::getTaskId).collect(Collectors.toSet()));

        // 分别处理：只完成指定的 first，second 仍活动且审批中。
        approval.approve(zhangsan, decision(processId, firstTaskId, 1));
        assertEquals(审批中, processStatus(processId));
        assertEquals(1L, taskService.createTaskQuery().taskId(secondTaskId).count());
        ProcessVo remaining = pending(zhangsan).getRecords().get(0);
        assertEquals(1, remaining.getPendingTasks().size());
        assertEquals(secondTaskId, remaining.getPendingTasks().get(0).getTaskId());
        assertEquals(secondTaskId, remaining.getTaskId());

        // 过期任务被拒：重复处理 first 返回 403，second 不受影响。
        BusinessException stale = assertThrows(BusinessException.class,
                () -> approval.approve(zhangsan, decision(processId, firstTaskId, 1)));
        assertEquals(403, stale.getCode());
        assertEquals(1L, taskService.createTaskQuery().taskId(secondTaskId).count());

        approval.approve(zhangsan, decision(processId, secondTaskId, 1));
        assertEquals(已通过, processStatus(processId));
        assertEquals(0, pending(zhangsan).getTotal());
    }

    @Test
    public void sameUserDualTasksCanBeTransferredAndAddSignedSeparately() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");

        Approval.StartOutcome started = approval.startUp(alice, publishedLeaveForm());
        Long processId = started.processId();
        String instanceId = started.processInstanceId();
        String firstTaskId = taskIdByKey(instanceId, "first");
        String secondTaskId = taskIdByKey(instanceId, "second");

        // 转办指定任务：只改派 first，second 及其处理人保持不变。
        approval.transfer(zhangsan, processId, transferVo(firstTaskId, 4L));
        assertEquals("lisi", taskService.createTaskQuery().taskId(firstTaskId).singleResult().getAssignee());
        assertEquals("zhangsan", taskService.createTaskQuery().taskId(secondTaskId).singleResult().getAssignee());
        assertEquals(1, pending(lisi).getTotal());
        assertEquals(firstTaskId, pending(lisi).getRecords().get(0).getTaskId());
        assertEquals(1, pending(zhangsan).getTotal());
        assertEquals(secondTaskId, pending(zhangsan).getRecords().get(0).getTaskId());
        assertEquals(审批中, processStatus(processId));

        // 原处理人不能再用已转出的任务 id 转办/加签；新处理人也不能用别人的任务 id。
        assertNamed201(() -> approval.transfer(zhangsan, processId, transferVo(firstTaskId, 5L)),
                "只有当前处理人可以转办");
        assertNamed201(() -> approval.transfer(lisi, processId, transferVo(secondTaskId, 5L)),
                "只有当前处理人可以转办");

        // 加签指定 remaining 任务：只挂起 second 并创建加签任务，lisi 的 first 不受影响。
        approval.addSign(zhangsan, processId, addSignVo(secondTaskId, 1, List.of(5L)));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = " + processId
                + " AND engine_task_id = '" + secondTaskId + "' AND status = 'PENDING' AND assignee_id = 5"));
        assertEquals("zhangsan", taskService.createTaskQuery().taskId(secondTaskId).singleResult().getAssignee(),
                "前加签不改派原任务，仅挂起");
        assertEquals("lisi", taskService.createTaskQuery().taskId(firstTaskId).singleResult().getAssignee());
        ProcessVo signerRow = pending(eve).getRecords().get(0);
        assertEquals(ProcessApprovalSupport.ACTION_KIND_ADD_SIGN, signerRow.getActionKind());

        // 分别处理：lisi 通过被转办的任务，整条审批仍在等待 second 分支。
        approval.approve(lisi, decision(processId, firstTaskId, 1));
        assertEquals(审批中, processStatus(processId));
        assertEquals(1L, taskService.createTaskQuery().taskId(secondTaskId).count());

        // 加签人通过后回到 zhangsan，再通过 second 才结束整条审批。
        approval.approve(eve, decision(processId, String.valueOf(signerRow.getTaskId()), 1));
        assertEquals(审批中, processStatus(processId));
        approval.approve(zhangsan, decision(processId, secondTaskId, 1));
        assertEquals(已通过, processStatus(processId));
        assertEquals(0, pending(zhangsan).getTotal());
        assertEquals(0, pending(lisi).getTotal());
        assertEquals(0, pending(eve).getTotal());
    }

    @Test
    public void wrongTaskAndProcessCombinationsAreRejectedWithoutTouchingOtherTasks() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");

        Approval.StartOutcome approvalA = approval.startUp(alice, publishedLeaveForm());
        Approval.StartOutcome approvalB = approval.startUp(alice, publishedLeaveForm());
        String aFirst = taskIdByKey(approvalA.processInstanceId(), "first");
        String aSecond = taskIdByKey(approvalA.processInstanceId(), "second");
        String bFirst = taskIdByKey(approvalB.processInstanceId(), "first");
        String bSecond = taskIdByKey(approvalB.processInstanceId(), "second");

        // 错误的审批与任务组合：用 B 的任务处理 A，三种动作全部拒绝。
        BusinessException wrongApprove = assertThrows(BusinessException.class,
                () -> approval.approve(zhangsan, decision(approvalA.processId(), bFirst, 1)));
        assertEquals(403, wrongApprove.getCode());
        BusinessException wrongReject = assertThrows(BusinessException.class,
                () -> approval.approve(zhangsan, decision(approvalA.processId(), bFirst, -1)));
        assertEquals(403, wrongReject.getCode());
        assertNamed201(() -> approval.transfer(zhangsan, approvalA.processId(), transferVo(bFirst, 4L)),
                "待办任务不属于当前审批或已失效");
        assertNamed201(() -> approval.addSign(zhangsan, approvalA.processId(), addSignVo(bFirst, 1, List.of(4L))),
                "待办任务不属于当前审批或已失效");

        // 缺失任务 ID：转办/加签都不再默认取第一项。
        assertNamed201(() -> approval.transfer(zhangsan, approvalA.processId(), transferVo(null, 4L)),
                "待办任务标识不能为空");
        assertNamed201(() -> approval.addSign(zhangsan, approvalA.processId(), addSignVo(null, 1, List.of(4L))),
                "待办任务标识不能为空");

        // 越权：lisi 尚未持有 A 的任务，用 zhangsan 的任务 id 被拒。
        assertNamed201(() -> approval.transfer(lisi, approvalA.processId(), transferVo(aFirst, 4L)),
                "只有当前处理人可以转办");
        assertNamed201(() -> approval.addSign(lisi, approvalA.processId(), addSignVo(aFirst, 1, List.of(5L))),
                "只有当前处理人可以加签");
        BusinessException outsiderApprove = assertThrows(BusinessException.class,
                () -> approval.approve(lisi, decision(approvalA.processId(), aFirst, 1)));
        assertEquals(403, outsiderApprove.getCode());

        // 过期任务：先处理掉 A 的 first，再用该任务 id 发起三种动作全部被拒。
        approval.approve(zhangsan, decision(approvalA.processId(), aFirst, 1));
        BusinessException staleApprove = assertThrows(BusinessException.class,
                () -> approval.approve(zhangsan, decision(approvalA.processId(), aFirst, 1)));
        assertEquals(403, staleApprove.getCode());
        assertNamed201(() -> approval.transfer(zhangsan, approvalA.processId(), transferVo(aFirst, 4L)),
                "待办任务不属于当前审批或已失效");
        assertNamed201(() -> approval.addSign(zhangsan, approvalA.processId(), addSignVo(aFirst, 1, List.of(4L))),
                "待办任务不属于当前审批或已失效");

        // 其他任务及其处理人保持不变：A 的 second 仍由 zhangsan 持有；B 两个任务都完好。
        assertEquals(审批中, processStatus(approvalA.processId()));
        assertEquals("zhangsan", taskService.createTaskQuery().taskId(aSecond).singleResult().getAssignee());
        assertEquals("zhangsan", taskService.createTaskQuery().taskId(bFirst).singleResult().getAssignee());
        assertEquals("zhangsan", taskService.createTaskQuery().taskId(bSecond).singleResult().getAssignee());
        assertEquals(2, pending(zhangsan).getTotal(), "A、B 各一条待处理行（每人每审批一行）");
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id IN ("
                + approvalA.processId() + "," + approvalB.processId() + ")"));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record WHERE action_type IN ('TRANSFER','ADD_SIGN') "
                + "AND process_id IN (" + approvalA.processId() + "," + approvalB.processId() + ")"));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = "
                + approvalA.processId() + " AND action_type = 'APPROVE'"));
    }

    @Test
    public void httpTransferAndAddSignRequireTaskId() throws Exception {
        SysUser alice = user(2L, "alice", "小艾");
        Approval.StartOutcome started = approval.startUp(alice, publishedLeaveForm());
        Long processId = started.processId();
        String firstTaskId = taskIdByKey(started.processInstanceId(), "first");
        String zhangsanToken = loginToken("zhangsan");

        mockMvc.perform(post("/admin/process/transfer/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetUserId\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("待办任务标识不能为空"));
        mockMvc.perform(post("/admin/process/addSign/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"signType\":1,\"assigneeIds\":[4]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("待办任务标识不能为空"));

        // 合法 taskId 仍可正常转办（HTTP 形状回归）。
        mockMvc.perform(post("/admin/process/transfer/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taskId\":\"" + firstTaskId + "\",\"targetUserId\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private String taskIdByKey(String processInstanceId, String taskDefinitionKey) {
        return taskService.createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey(taskDefinitionKey)
                .singleResult()
                .getId();
    }

    private String loginToken(String username) throws Exception {
        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(loginBody, "$.data.token");
    }

    private IPage<ProcessVo> pending(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 10), user);
    }

    private int processStatus(Long processId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        return status == null ? 0 : status;
    }

    private long count(String sql) {
        Long result = jdbcTemplate.queryForObject(sql, Long.class);
        return result == null ? 0L : result;
    }

    private void assertNamed201(Runnable action, String expectedMessage) {
        BusinessException refused = assertThrows(BusinessException.class, action::run);
        assertEquals(201, refused.getCode());
        assertEquals(expectedMessage, refused.getMessage());
    }

    private static ApprovalVo decision(Long processId, String taskId, int status) {
        ApprovalVo vo = new ApprovalVo();
        vo.setProcessId(processId);
        vo.setTaskId(taskId);
        vo.setStatus(status);
        return vo;
    }

    private static AddSignVo addSignVo(String taskId, int signType, List<Long> assigneeIds) {
        AddSignVo vo = new AddSignVo();
        vo.setTaskId(taskId);
        vo.setSignType(signType);
        vo.setAssigneeIds(assigneeIds);
        return vo;
    }

    private static TransferVo transferVo(String taskId, Long targetUserId) {
        TransferVo vo = new TransferVo();
        vo.setTaskId(taskId);
        vo.setTargetUserId(targetUserId);
        return vo;
    }

    private static ProcessFormVo publishedLeaveForm() {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(1L);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"days\":1},\"formShowData\":{\"请假天数\":1}}");
        return form;
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }

    private static byte[] parallelSameAssigneeZip() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream bpmn = ApprovalTaskSelectionContractTest.class.getClassLoader()
                     .getResourceAsStream("process/approval-parallel-same-assignee.bpmn20.xml");
             ZipOutputStream zip = new ZipOutputStream(bytes)) {
            if (bpmn == null) {
                throw new IllegalStateException("同人双任务合同 BPMN 不存在");
            }
            zip.putNextEntry(new ZipEntry("approval-parallel-same-assignee.bpmn20.xml"));
            bpmn.transferTo(zip);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }

    @AfterEach
    void clearFlowableEngineState() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }
}
