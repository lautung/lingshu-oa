package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.AddSignVo;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessTaskVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.history.HistoricTaskInstance;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
 * 并行启动与全路径汇合合同（#600，P3b）：
 * <ul>
 *   <li>设计定义与发布产物支持顶层并行路径（不嵌套），路径内支持顺序、条件、或签与会签；</li>
 *   <li>模拟遍历全部路径、同人多职责提示、无人节点整组回退并定位具体节点；</li>
 *   <li>真实执行启动所需任一节点无人可审整组回退（不产生半启动状态）；</li>
 *   <li>同人不同职责分别留痕、拒绝取消其他路径及加签；</li>
 *   <li>最后两人并发通过只触发一次后续步骤。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class ParallelApprovalContractTest {

    private static final int 审批中 = 1;
    private static final int 审批通过 = 2;
    private static final int 已拒绝 = -1;

    private static final String PARALLEL_PATHS_DESIGN = """
            {"version":1,"nodes":[
              {"id":"par_1","type":"PARALLEL","name":"部门并行",
               "paths":[
                 {"id":"path_1","name":"财务路径","nodes":[
                   {"id":"node_1","type":"APPROVAL","name":"财务审批",
                    "approver":{"sourceType":"USER","targetId":3}}]},
                 {"id":"path_2","name":"行政路径","nodes":[
                   {"id":"node_2","type":"APPROVAL","name":"行政审批",
                    "approver":{"sourceType":"ROLE","targetId":823}}]}
               ]},
              {"id":"node_3","type":"APPROVAL","name":"汇合后公共审批",
               "approver":{"sourceType":"USER","targetId":4}}
            ]}
            """;

    private static final String PARALLEL_FULL_DESIGN = """
            {"version":1,"nodes":[
              {"id":"par_1","type":"PARALLEL","name":"部门并行",
               "paths":[
                 {"id":"path_1","name":"财务路径","nodes":[
                   {"id":"node_1","type":"APPROVAL","name":"财务审批",
                    "approver":{"sourceType":"USER","targetId":3}},
                   {"id":"cond_1","type":"CONDITION","name":"金额加审",
                    "branches":[
                      {"id":"branch_1","name":"大额",
                       "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                       "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务会签",
                                 "approver":{"sourceType":"ROLE","targetId":821},
                                 "approvalMode":"COUNTERSIGN"}]}
                    ],
                    "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}]},
                 {"id":"path_2","name":"行政路径","nodes":[
                   {"id":"node_3","type":"APPROVAL","name":"行政审批",
                    "approver":{"sourceType":"ROLE","targetId":823}}]}
               ]},
              {"id":"node_4","type":"APPROVAL","name":"汇合后公共审批",
               "approver":{"sourceType":"USER","targetId":4}}
            ]}
            """;

    private static final String SAME_PERSON_DESIGN = """
            {"version":1,"nodes":[
              {"id":"par_1","type":"PARALLEL","name":"部门并行",
               "paths":[
                 {"id":"path_1","name":"财务路径","nodes":[
                   {"id":"node_1","type":"APPROVAL","name":"财务审批",
                    "approver":{"sourceType":"USER","targetId":3}}]},
                 {"id":"path_2","name":"行政路径","nodes":[
                   {"id":"node_2","type":"APPROVAL","name":"行政审批",
                    "approver":{"sourceType":"USER","targetId":3}}]}
               ]},
              {"id":"node_3","type":"APPROVAL","name":"汇合后公共审批",
               "approver":{"sourceType":"USER","targetId":4}}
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
    private ApprovalListReader approvalListReader;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private TaskService taskService;

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }

    @AfterEach
    void clearState() {
        jdbcTemplate.update("UPDATE sys_user SET status = 1, is_deleted = 0 WHERE id IN (2, 3, 4, 5)");
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

    @Test
    void publishesParallelForkJoinAndSimulationTraversesPathsWithSamePersonHint() throws Exception {
        long templateId = publishVisual("并行启动与汇合", PARALLEL_FULL_DESIGN);

        String sidecar = artifactEntry(templateId, "oa-approvers.json");
        assertEquals("财务审批", JsonPath.read(sidecar, "$.rules[0].nodeName"));
        assertEquals("财务会签", JsonPath.read(sidecar, "$.rules[1].nodeName"));
        assertEquals("行政审批", JsonPath.read(sidecar, "$.rules[2].nodeName"));
        assertTrue(sidecar.contains("\"approvalMode\":\"COUNTERSIGN\""), sidecar);
        assertFalse(sidecar.contains("\"nodeName\":\"汇合后公共审批\""),
                "并行路径外的公共节点保持旧 sidecar 形状");
        String bpmn = artifactEntry(templateId, "visual_" + templateId + "_v1.bpmn20.xml");
        assertTrue(bpmn.contains("<parallelGateway id=\"__split_par_1\"/>"), bpmn);
        assertTrue(bpmn.contains("<parallelGateway id=\"__merge_par_1\"/>"), bpmn);
        assertTrue(bpmn.contains("sourceRef=\"__merge_par_1\" targetRef=\"node_4\""), bpmn);

        // 模拟：路径内顺序、条件、或签与会签全部遍历；同人多职责提示。
        JsonNode run = simulate(templateId, 2L, Map.of("amount", "6000"), adminToken()).path("data");
        assertTrue(run.path("success").asBoolean(), run.toString());
        List<JsonNode> steps = steps(run);
        assertEquals("PARALLEL", steps.get(0).path("nodeType").asText());
        assertEquals("par_1", steps.get(0).path("nodeId").asText());
        assertEquals("node_1", steps.get(1).path("nodeId").asText());
        assertEquals("path_1", steps.get(1).path("parallelPathId").asText());
        assertEquals("财务路径", steps.get(1).path("parallelPathName").asText());
        assertEquals("cond_1", steps.get(2).path("nodeId").asText());
        assertEquals("branch_1", steps.get(2).path("selectedBranchId").asText());
        assertEquals("node_2", steps.get(3).path("nodeId").asText());
        assertEquals("COUNTERSIGN", steps.get(3).path("approvalMode").asText());
        assertFalse(steps.get(3).path("candidate").asBoolean());
        assertEquals("node_3", steps.get(4).path("nodeId").asText());
        assertEquals("OR", steps.get(4).path("approvalMode").asText());
        assertTrue(steps.get(4).path("candidate").asBoolean());
        assertEquals("node_4", steps.get(5).path("nodeId").asText());
        assertTrue(steps.get(5).path("parallelNodeId").isMissingNode()
                || steps.get(5).path("parallelNodeId").isNull(), "汇合后公共节点不属于并行路径");

        // zhangsan 同时承担财务审批（指定人员）与行政审批（或签候选）。
        assertTrue(steps.get(1).path("sameApproverAcrossPaths").asBoolean());
        assertEquals("node_3", steps.get(1).path("parallelWithNodeId").asText());
        assertTrue(steps.get(4).path("sameApproverAcrossPaths").asBoolean());
        assertEquals("node_1", steps.get(4).path("parallelWithNodeId").asText());
        String warnings = run.path("warnings").toString();
        assertTrue(warnings.contains("并行路径同人多职责"), warnings);
        assertTrue(warnings.contains("张三"), warnings);
        assertTrue(warnings.contains("财务审批"), warnings);
        assertTrue(warnings.contains("行政审批"), warnings);

        // 金额未达阈值时条件走默认分支，会签节点不在预计路径上。
        JsonNode small = simulate(templateId, 2L, Map.of("amount", "1000"), adminToken()).path("data");
        assertTrue(small.path("success").asBoolean(), small.toString());
        List<String> smallIds = steps(small).stream().map(step -> step.path("nodeId").asText()).toList();
        assertEquals(List.of("par_1", "node_1", "cond_1", "node_3", "node_4"), smallIds);
    }

    @Test
    void advancingOneParallelPathKeepsOtherPathOpenBlockUntilThatNodeActuallyRecovers() throws Exception {
        long templateId = publishVisual("并行推进保留其它路径阻断", """
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行",
                   "paths":[
                     {"id":"path_1","name":"财务路径","nodes":[
                       {"id":"node_1","type":"APPROVAL","name":"财务初审",
                        "approver":{"sourceType":"USER","targetId":3}},
                       {"id":"node_2","type":"APPROVAL","name":"财务复核",
                        "approver":{"sourceType":"ROLE","targetId":825}}]},
                     {"id":"path_2","name":"行政路径","nodes":[
                       {"id":"node_3","type":"APPROVAL","name":"行政审批",
                        "approver":{"sourceType":"USER","targetId":4}}]}
                   ]}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();

        // 财务路径推进到 node_2 时无人可审：外层回滚，node_1 任务保留，阻断 OPEN 独立落库。
        BusinessException blocked = assertThrows(BusinessException.class,
                () -> approve(zhangsan()));
        assertEquals(201, blocked.getCode());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_exception "
                + "WHERE process_id = ? AND node_id = 'node_2' AND status = 'OPEN'", processId));
        assertEquals(1, pendingOf(zhangsan()).size());

        // 行政路径正常通过：不得把财务路径仍真实存在的 node_2 阻断一并清成已恢复。
        approve(lisi());
        assertEquals(审批中, processStatus(processId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_exception "
                + "WHERE process_id = ? AND node_id = 'node_2' AND status = 'OPEN'", processId));

        // 修复组织后重试财务路径：node_2 任务创建，对应阻断才置为 RESOLVED，最终汇合通过。
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (825, 5, 0)");
        approve(zhangsan());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_exception "
                + "WHERE process_id = ? AND node_id = 'node_2' AND status = 'OPEN'", processId));
        assertEquals(1, pendingOf(eve()).size());
        approve(eve());
        assertEquals(审批通过, processStatus(processId));
    }

    @Test
    void publishCheckCountsParallelStatsAndWarnsSamePersonAcrossPaths() throws Exception {
        long versionId = saveVisual("并行发布检查", PARALLEL_FULL_DESIGN);
        JsonNode run = simulate(versionId, 2L, Map.of("amount", "6000"), adminToken()).path("data");
        assertTrue(run.path("success").asBoolean(), run.toString());

        String response = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .get("/admin/process/processTemplate/publishCheck/" + versionId)
                                .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        JsonNode check = objectMapper.readTree(response).path("data");
        assertEquals(4, check.path("stats").path("nodeCount").asInt());
        assertEquals(3, check.path("stats").path("longestPath").asInt());
        assertEquals(1, check.path("stats").path("branchCount").asInt());
        String warnings = check.path("warnings").toString();
        assertTrue(warnings.contains("并行路径同人多职责"), warnings);
        assertTrue(warnings.contains("PARALLEL_SAME_APPROVER"), warnings);
        assertTrue(check.path("blocking").isEmpty(), check.path("blocking").toString());
    }

    @Test
    void parallelStartWithNoApproverRollsBackWholeGroupAndNamesTheNode() throws Exception {
        long templateId = publishVisual("并行启动无人回退", PARALLEL_PATHS_DESIGN);

        // 发布后让行政路径的角色失去全部成员：整组启动回退，不产生半启动状态。
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = 823");
        BusinessException failure = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(templateId)));
        assertEquals(201, failure.getCode());
        assertTrue(failure.getMessage().contains("行政审批"), failure.getMessage());
        assertEquals("审批节点[行政审批]审批人无法解析（角色）", failure.getMessage());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process WHERE process_template_id = ?", templateId));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count(), "整组回退不得残留运行时实例");
        assertEquals(0L, taskService.createTaskQuery().count(), "整组回退不得残留活动任务");
        assertTrue(pendingOf(zhangsan()).isEmpty(), "另一路径也不得留下半启动待办");

        // 模拟同样整次失败并定位到具体节点与发起时阻止阶段。
        JsonNode run = simulate(templateId, 2L, Map.of(), adminToken()).path("data");
        assertFalse(run.path("success").asBoolean(), run.toString());
        assertEquals("node_2", run.path("errorNodeId").asText());
        assertEquals("行政审批", run.path("errorNodeName").asText());
        assertEquals("START", run.path("errorPhase").asText());
        assertTrue(run.path("error").asText().contains("行政审批"), run.toString());

        // 修复组织后重试成功：两条路径同时生成任务。
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (823, 3, 0)");
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (823, 4, 0)");
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        assertEquals(审批中, processStatus(processId));
        assertEquals(1, pendingOf(zhangsan()).size());
        assertEquals(2L, taskService.createTaskQuery()
                .processInstanceId(processInstanceId(processId)).count(),
                "财务指定任务 + 行政或签候选任务同时启动");
    }

    @Test
    void parallelCountersignStartWithNoApproverRollsBackAndNamesTheNode() throws Exception {
        long templateId = publishVisual("并行会签无人回退", """
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行",
                   "paths":[
                     {"id":"path_1","name":"财务路径","nodes":[
                       {"id":"node_1","type":"APPROVAL","name":"财务审批",
                        "approver":{"sourceType":"USER","targetId":3}}]},
                     {"id":"path_2","name":"行政路径","nodes":[
                       {"id":"node_2","type":"APPROVAL","name":"行政会签",
                        "approver":{"sourceType":"ROLE","targetId":821},
                        "approvalMode":"COUNTERSIGN"}]}
                   ]}
                ]}
                """);
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = 821");
        BusinessException failure = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(templateId)));
        assertEquals(201, failure.getCode());
        assertEquals("审批节点[行政会签]审批人无法解析（角色）", failure.getMessage());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process WHERE process_template_id = ?", templateId));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count());
        assertTrue(pendingOf(zhangsan()).isEmpty());
    }

    @Test
    void samePersonDifferentResponsibilitiesAreHandledIndependentlyAndRecordedSeparately()
            throws Exception {
        long templateId = publishVisual("同人多职责独立处理", SAME_PERSON_DESIGN);

        JsonNode run = simulate(templateId, 2L, Map.of(), adminToken()).path("data");
        assertTrue(run.path("success").asBoolean(), run.toString());
        assertTrue(run.path("warnings").toString().contains("并行路径同人多职责"), run.toString());

        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        String instanceId = processInstanceId(processId);

        List<ProcessVo> rows = pendingOf(zhangsan());
        assertEquals(1, rows.size(), "同一人同一审批待处理一行");
        ProcessVo row = rows.get(0);
        assertEquals(2, row.getPendingTasks().size(), "两个职责各自一条待办任务");
        assertEquals(java.util.Set.of("财务审批", "行政审批"),
                row.getPendingTasks().stream().map(ProcessTaskVo::getTaskName)
                        .collect(java.util.stream.Collectors.toSet()));
        assertEquals(2L, taskService.createTaskQuery().processInstanceId(instanceId).count());

        String firstTaskId = row.getPendingTasks().get(0).getTaskId();
        String secondTaskId = row.getPendingTasks().get(1).getTaskId();
        assertFalse(firstTaskId.equals(secondTaskId));

        approval.approve(zhangsan(), decision(processId, firstTaskId, 1));
        assertEquals(审批中, processStatus(processId), "完成一条路径不终结其他路径");
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? "
                + "AND action_type = 'APPROVE' AND operate_user_id = 3", processId));
        assertEquals(1, pendingOf(zhangsan()).get(0).getPendingTasks().size());
        assertEquals(1L, taskService.createTaskQuery().processInstanceId(instanceId).count());

        approval.approve(zhangsan(), decision(processId, secondTaskId, 1));
        assertEquals(审批中, processStatus(processId), "全部路径通过后才继续公共节点");
        assertEquals(2L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? "
                + "AND action_type = 'APPROVE' AND operate_user_id = 3", processId),
                "同人不同职责分别留痕");
        assertTrue(pendingOf(zhangsan()).isEmpty());
        assertEquals(1, pendingOf(lisi()).size());
        assertEquals("汇合后公共审批", pendingOf(lisi()).get(0).getPendingTasks().get(0).getTaskName());

        approve(lisi());
        assertEquals(审批通过, processStatus(processId));
        assertEquals(0L, taskService.createTaskQuery().processInstanceId(instanceId).count());
    }

    @Test
    void rejectionInOnePathCancelsOtherPathTaskAndPendingAddSign() throws Exception {
        long templateId = publishVisual("并行拒绝收尾", """
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行",
                   "paths":[
                     {"id":"path_1","name":"财务路径","nodes":[
                       {"id":"node_1","type":"APPROVAL","name":"财务审批",
                        "approver":{"sourceType":"USER","targetId":3}}]},
                     {"id":"path_2","name":"行政路径","nodes":[
                       {"id":"node_2","type":"APPROVAL","name":"行政审批",
                        "approver":{"sourceType":"USER","targetId":4}}]}
                   ]},
                  {"id":"node_3","type":"APPROVAL","name":"汇合后公共审批",
                   "approver":{"sourceType":"USER","targetId":5}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        String instanceId = processInstanceId(processId);
        ProcessVo lisiRow = pendingOf(lisi()).get(0);
        ProcessVo zhangsanRow = pendingOf(zhangsan()).get(0);

        // 另一路径上有未完成的前加签批次。
        AddSignVo sign = new AddSignVo();
        sign.setTaskId(lisiRow.getTaskId());
        sign.setSignType(1);
        sign.setAssigneeIds(List.of(5L));
        approval.addSign(lisi(), processId, sign);
        assertEquals(1, pendingOf(eve()).size());

        approval.approve(zhangsan(), decision(zhangsanRow, 已拒绝));

        assertEquals(已拒绝, processStatus(processId));
        assertEquals(0L, taskService.createTaskQuery().processInstanceId(instanceId).count(),
                "其他路径活动任务必须取消");
        assertEquals(0L, runtimeService.createProcessInstanceQuery().processInstanceId(instanceId).count(),
                "整实例结束");
        assertTrue(pendingOf(zhangsan()).isEmpty());
        assertTrue(pendingOf(lisi()).isEmpty(), "被取消路径不得残留待办");
        assertTrue(pendingOf(eve()).isEmpty(), "未完成加签任务随整实例拒绝取消");
        HistoricTaskInstance cancelled = historyService.createHistoricTaskInstanceQuery()
                .taskId(lisiRow.getTaskId()).singleResult();
        assertEquals("审批被拒绝", cancelled.getDeleteReason());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = ? "
                + "AND status = 'DESTROYED' AND cancel_reason = '审批被拒绝'", processId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? "
                + "AND action_type = 'REJECT' AND operate_user_id = 3", processId));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? "
                + "AND action_type = 'REJECT' AND operate_user_id = 4", processId),
                "被取消者不计为拒绝");
    }

    @Test
    void lastTwoConcurrentApprovalsTriggerNextStepOnlyOnce() throws Exception {
        long templateId = publishVisual("并行并发汇合", """
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行",
                   "paths":[
                     {"id":"path_1","name":"财务路径","nodes":[
                       {"id":"node_1","type":"APPROVAL","name":"财务审批",
                        "approver":{"sourceType":"USER","targetId":3}}]},
                     {"id":"path_2","name":"行政路径","nodes":[
                       {"id":"node_2","type":"APPROVAL","name":"行政审批",
                        "approver":{"sourceType":"USER","targetId":4}}]}
                   ]},
                  {"id":"node_3","type":"APPROVAL","name":"汇合后公共审批",
                   "approver":{"sourceType":"USER","targetId":5}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        String instanceId = processInstanceId(processId);
        String firstTaskId = pendingOf(zhangsan()).get(0).getTaskId();
        String secondTaskId = pendingOf(lisi()).get(0).getTaskId();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<Throwable> first = executor.submit(() -> {
                ready.countDown();
                awaitLatch(go);
                try {
                    approval.approve(zhangsan(), decision(processId, firstTaskId, 1));
                    return null;
                } catch (Throwable failure) {
                    return failure;
                }
            });
            Future<Throwable> second = executor.submit(() -> {
                ready.countDown();
                awaitLatch(go);
                try {
                    approval.approve(lisi(), decision(processId, secondTaskId, 1));
                    return null;
                } catch (Throwable failure) {
                    return failure;
                }
            });
            assertTrue(ready.await(10, TimeUnit.SECONDS), "并发双方应同时就绪");
            go.countDown();
            Throwable firstFailure = first.get(10, TimeUnit.SECONDS);
            Throwable secondFailure = second.get(10, TimeUnit.SECONDS);
            assertNull(firstFailure, "最后两位并发通过都应成功: " + firstFailure);
            assertNull(secondFailure, "最后两位并发通过都应成功: " + secondFailure);
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }

        assertEquals(审批中, processStatus(processId));
        assertEquals(1L, taskService.createTaskQuery().processInstanceId(instanceId).count(),
                "汇合后的后续步骤只创建一次任务");
        assertEquals(1, pendingOf(eve()).size());
        assertEquals(0L, taskService.createTaskQuery().processInstanceId(instanceId)
                .taskDefinitionKey("node_3").count() - 1, "后续节点任务不得重复");
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? "
                + "AND action_type = 'APPROVE' AND operate_user_id = 3", processId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? "
                + "AND action_type = 'APPROVE' AND operate_user_id = 4", processId));

        approve(eve());
        assertEquals(审批通过, processStatus(processId));
        assertEquals(0L, taskService.createTaskQuery().processInstanceId(instanceId).count());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? "
                + "AND action_type = 'APPROVE' AND operate_user_id = 5", processId));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("并发合同等待超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发合同被中断", e);
        }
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
        body.put("formProps", "[{\"type\":\"inputNumber\",\"field\":\"amount\","
                + "\"title\":\"报销金额\",\"props\":{\"precision\":2}}]");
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

    private JsonNode simulate(long versionId, long applicantId,
                              Map<String, Object> testData, String token) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", applicantId);
        body.put("testData", testData);
        String response = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }

    private static List<JsonNode> steps(JsonNode run) {
        List<JsonNode> list = new ArrayList<>();
        JsonNode steps = run.path("steps");
        if (steps.isArray()) {
            for (JsonNode step : steps) {
                list.add(step);
            }
        }
        return list;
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

    private List<ProcessVo> pendingOf(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 10), user).getRecords();
    }

    private void approve(SysUser user) {
        List<ProcessVo> tasks = pendingOf(user);
        assertFalse(tasks.isEmpty(), user.getUsername() + " 应有待处理任务");
        approval.approve(user, decision(tasks.get(0), 1));
    }

    private ApprovalVo decision(ProcessVo row, int status) {
        return decision(row.getId(), row.getTaskId(), status);
    }

    private ApprovalVo decision(Long processId, String taskId, int status) {
        ApprovalVo vo = new ApprovalVo();
        vo.setProcessId(processId);
        vo.setTaskId(taskId);
        vo.setStatus(status);
        return vo;
    }

    private int processStatus(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
    }

    private String processInstanceId(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?", String.class, processId);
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

    private static SysUser eve() {
        return user(5L, "eve", "小叶");
    }

    private static SysUser user(long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }
}
