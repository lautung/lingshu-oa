package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 多级审批顺序与画布编辑合同（#573，ADR 0091/0094，A13）：设计节点数组顺序即实际审批顺序，
 * 上下移动后的顺序、分支内节点顺序与逐层汇合都按新顺序生成真实 Flowable 待办；连续同人保留
 * 各自处理记录；复制产生的新 id 不重复且可直接发布运行。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class VisualMultiLevelOrderContractTest {

    private static final int 审批中 = 1;
    private static final int 审批通过 = 2;
    private static final String FORM_PROPS = """
            [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
              "props":{"precision":2}}]
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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

    private final ObjectMapper objectMapper = new ObjectMapper();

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
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

    @Test
    void sequentialApprovalNodesFollowDesignOrderAndPendingWorklist() throws Exception {
        long templateId = publishVisual("多级顺序审批", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"A 一审",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"B 二审",
                   "approver":{"sourceType":"USER","targetId":4}},
                  {"id":"node_3","type":"APPROVAL","name":"C 三审",
                   "approver":{"sourceType":"USER","targetId":5}}
                ]}
                """, "[]");

        approval.startUp(alice(), form(templateId, null));
        Long processId = latestProcessId();
        assertEquals(审批中, processStatus(processId));
        assertEquals("node_1", currentTaskKey(processId), "首个待办必须来自设计顺序第一个节点");
        assertPendingOnly(zhangsan(), 1);
        assertPendingOnly(lisi(), 0);
        assertPendingOnly(eve(), 0);

        approve(zhangsan());
        assertEquals(审批中, processStatus(processId));
        assertEquals("node_2", currentTaskKey(processId));
        assertPendingOnly(zhangsan(), 0);
        assertPendingOnly(lisi(), 1);
        assertPendingOnly(eve(), 0);

        approve(lisi());
        assertEquals(审批中, processStatus(processId));
        assertEquals("node_3", currentTaskKey(processId));
        assertPendingOnly(eve(), 1);

        approve(eve());
        assertEquals(审批通过, processStatus(processId));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count());
        assertEquals(3L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? AND action_type = 'APPROVE'",
                Long.class, processId));
        assertEquals(List.of(3L, 4L, 5L), approveRecordUsers(processId));
    }

    @Test
    void reorderedDesignRunsNewPendingOrderAndConsecutiveSamePersonKeepsRecords() throws Exception {
        // 画布把 C 上移到首位、A 与 B 由同一人处理：C(eve) → A(zhangsan) → B(zhangsan)。
        long templateId = publishVisual("调整顺序后审批", """
                {"version":1,"nodes":[
                  {"id":"node_3","type":"APPROVAL","name":"C 三审",
                   "approver":{"sourceType":"USER","targetId":5}},
                  {"id":"node_1","type":"APPROVAL","name":"A 一审",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"B 二审",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """, "[]");

        approval.startUp(alice(), form(templateId, null));
        Long processId = latestProcessId();
        assertEquals("node_3", currentTaskKey(processId), "调整顺序后首个待办应为 C");
        assertPendingOnly(eve(), 1);
        assertPendingOnly(zhangsan(), 0);
        assertPendingOnly(lisi(), 0);

        approve(eve());
        assertEquals("node_1", currentTaskKey(processId));
        assertPendingOnly(eve(), 0);
        assertPendingOnly(zhangsan(), 1);

        approve(zhangsan());
        assertEquals(审批中, processStatus(processId), "连续同人节点不去重，需分别处理");
        assertEquals("node_2", currentTaskKey(processId));
        assertPendingOnly(zhangsan(), 1);

        approve(zhangsan());
        assertEquals(审批通过, processStatus(processId));
        assertEquals(3L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? AND action_type = 'APPROVE'",
                Long.class, processId));
        assertEquals(List.of(5L, 3L, 3L), approveRecordUsers(processId),
                "连续同人应各留一条处理记录");
    }

    @Test
    void branchNodeOrderAndReorderFollowDesignAndMergeIntoTail() throws Exception {
        long original = publishVisual("分支内顺序审批", branchOrderDesign("node_1", "node_2"), FORM_PROPS);
        approval.startUp(alice(), form(original, "6000"));
        Long firstProcess = latestProcessId();
        assertEquals("node_1", currentTaskKey(firstProcess));
        assertPendingOnly(zhangsan(), 1);
        approve(zhangsan());
        assertEquals("node_2", currentTaskKey(firstProcess));
        assertPendingOnly(eve(), 1);
        approve(eve());
        assertEquals("node_4", currentTaskKey(firstProcess), "分支内节点处理完应汇合到公共后续节点");
        assertPendingOnly(lisi(), 1);
        approve(lisi());
        assertEquals(审批通过, processStatus(firstProcess));
        assertEquals(List.of(3L, 5L, 4L), approveRecordUsers(firstProcess));

        // 分支内两个节点上下移动后（node_2 在前、node_1 在后），真实待办顺序随之改变并仍正确汇合。
        long reordered = publishVisual("分支内调序审批", branchOrderDesign("node_2", "node_1"), FORM_PROPS);
        approval.startUp(alice(), form(reordered, "6000"));
        Long secondProcess = latestProcessId();
        assertEquals("node_2", currentTaskKey(secondProcess));
        assertPendingOnly(eve(), 1);
        approve(eve());
        assertEquals("node_1", currentTaskKey(secondProcess));
        assertPendingOnly(zhangsan(), 1);
        approve(zhangsan());
        assertEquals("node_4", currentTaskKey(secondProcess));
        assertPendingOnly(lisi(), 1);
        approve(lisi());
        assertEquals(审批通过, processStatus(secondProcess));
        assertEquals(List.of(5L, 3L, 4L), approveRecordUsers(secondProcess));
    }

    @Test
    void copiedNodeIdsRemainUniqueAndPublishable() throws Exception {
        // 复制节点会生成新 id（如 node_4），并插入原节点之后；结构校验与生成器按新 id 工作。
        long templateId = publishVisual("复制节点审批", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"A 一审",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"A 副本",
                   "approver":{"sourceType":"USER","targetId":4}},
                  {"id":"node_4","type":"APPROVAL","name":"B 二审",
                   "approver":{"sourceType":"USER","targetId":5}}
                ]}
                """, "[]");
        approval.startUp(alice(), form(templateId, null));
        Long processId = latestProcessId();
        assertEquals("node_1", currentTaskKey(processId));
        approve(zhangsan());
        assertEquals("node_2", currentTaskKey(processId));
        approve(lisi());
        assertEquals("node_4", currentTaskKey(processId));
        approve(eve());
        assertEquals(审批通过, processStatus(processId));
        assertEquals(List.of(3L, 4L, 5L), approveRecordUsers(processId));

        // 重复节点 id 在保存侧即被拒绝，复制不能产生重复标识。
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "重复标识审批",
                                "processTypeId", 1,
                                "processSource", "VISUAL",
                                "designDefinition", """
                                        {"version":1,"nodes":[
                                          {"id":"node_1","type":"APPROVAL","name":"甲",
                                           "approver":{"sourceType":"USER","targetId":3}},
                                          {"id":"node_1","type":"APPROVAL","name":"乙",
                                           "approver":{"sourceType":"USER","targetId":4}}
                                        ]}
                                        """))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批节点标识重复：node_1"));
    }

    private static String branchOrderDesign(String firstBranchNodeId, String secondBranchNodeId) {
        String node1 = """
                {"id":"node_1","type":"APPROVAL","name":"分支一审",
                 "approver":{"sourceType":"USER","targetId":3}}""";
        String node2 = """
                {"id":"node_2","type":"APPROVAL","name":"分支二审",
                 "approver":{"sourceType":"USER","targetId":5}}""";
        String first = "node_1".equals(firstBranchNodeId) ? node1 : node2;
        String second = "node_2".equals(secondBranchNodeId) ? node2 : node1;
        return """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[%s, %s]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}},
                  {"id":"node_4","type":"APPROVAL","name":"汇合后终审",
                   "approver":{"sourceType":"USER","targetId":4}}
                ]}
                """.formatted(first, second);
    }

    private void assertPendingOnly(SysUser user, int expected) {
        List<ProcessVo> pending = approvalListReader
                .pending(new Page<>(1, 10), user).getRecords();
        assertEquals(expected, pending.size(), user.getUsername() + " 的待办数量不符");
        if (expected == 0) {
            assertFalse(pending.iterator().hasNext());
        }
    }

    private void approve(SysUser user) {
        List<ProcessVo> tasks = approvalListReader
                .pending(new Page<>(1, 10), user).getRecords();
        assertFalse(tasks.isEmpty(), user.getUsername() + " 应有待处理任务");
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(tasks.get(0).getId());
        decision.setTaskId(tasks.get(0).getTaskId());
        decision.setStatus(1);
        approval.approve(user, decision);
    }

    private String currentTaskKey(Long processId) {
        String instanceId = jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?", String.class, processId);
        List<Task> tasks = taskService.createTaskQuery().processInstanceId(instanceId).list();
        assertEquals(1, tasks.size(), "顺序审批同一时刻应只有一个活动任务");
        return tasks.get(0).getTaskDefinitionKey();
    }

    private List<Long> approveRecordUsers(Long processId) {
        return jdbcTemplate.queryForList(
                "SELECT operate_user_id FROM oa_process_record WHERE process_id = ? "
                        + "AND action_type = 'APPROVE' ORDER BY id",
                Long.class, processId);
    }

    private long publishVisual(String name, String design, String formProps) throws Exception {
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
                .andExpect(jsonPath("$.code").value(200));
        long templateId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return templateId;
    }

    private ProcessFormVo form(long templateId, String amount) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues(amount == null
                ? "{\"formData\":{\"reason\":\"测试\"}}"
                : "{\"formData\":{\"amount\":\"" + amount + "\"}}");
        return form;
    }

    private int processStatus(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
    }

    private Long latestProcessId() {
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM oa_process", Long.class);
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
