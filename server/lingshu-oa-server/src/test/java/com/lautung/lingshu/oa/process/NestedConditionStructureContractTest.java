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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 嵌套分支与流程结构校验合同（#579，A03）：不可达分支阻断发布、调换顺序后真实路径正确、
 * 三层嵌套逐层自动汇合后进入公共节点、第四层与非法连线/无审批路径明确拒绝。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class NestedConditionStructureContractTest {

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
    void clearFixtures() {
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

    @Test
    void unsafeLowerThresholdBaselineBlocksPublishWhileReorderedDesignRoutesRealPaths()
            throws Exception {
        String unreachable = thresholdDesign("5000", "10000");
        long blocked = saveVisualTemplate("先五千后一万审批", unreachable, FORM_PROPS);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + blocked)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(
                        "条件分支节点[金额分流]的分支[超过 10000 元加审]永远不可达："
                                + "更高优先级分支[超过 5000 元加审]已覆盖其全部取值"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, blocked));

        // 调换顺序：先判断超过 10000，再判断超过 5000；部分重叠只是警告，可以发布。
        long published = publishVisualTemplate(
                "先一万后五千审批", thresholdDesign("10000", "5000"), FORM_PROPS);

        // 10000.00：第一条不命中，命中「超过 5000 元加审」（eve 的财务审批节点 node_3）。
        approval.startUp(lisi(), form(published, "10000"));
        approvePending(zhangsan(), latestProcessId());
        assertEquals(1, pendingFor(eve()).size(), "10000 应走超过 5000 分支");
        assertTrue(pendingFor(zhangsan()).isEmpty(), "10000 不应走超过 10000 分支");
        approvePending(eve(), latestProcessId());
        assertEquals(审批通过, processStatus(latestProcessId()));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", latestProcessId());

        // 10000.01：第一条「超过 10000 元加审」命中（zhangsan 的财务总监审批节点 node_2）。
        approval.startUp(lisi(), form(published, "10000.01"));
        approvePending(zhangsan(), latestProcessId());
        assertEquals(1, pendingFor(zhangsan()).size(), "10000.01 应走超过 10000 分支");
        assertTrue(pendingFor(eve()).isEmpty(), "10000.01 不应走超过 5000 分支");
        approvePending(zhangsan(), latestProcessId());
        assertEquals(审批通过, processStatus(latestProcessId()));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", latestProcessId());

        // 5000：两条条件都不命中，走默认分支直接通过。
        approval.startUp(lisi(), form(published, "5000"));
        approvePending(zhangsan(), latestProcessId());
        assertTrue(pendingFor(zhangsan()).isEmpty(), "5000 应走默认分支");
        assertTrue(pendingFor(eve()).isEmpty(), "5000 应走默认分支");
        assertEquals(审批通过, processStatus(latestProcessId()));
    }

    @Test
    void threeLevelNestedBranchesMergeLayerByLayerIntoCommonApprovalNode() throws Exception {
        long templateId = publishVisualTemplate("三层嵌套审批", NESTED_DESIGN, FORM_PROPS);

        assertEquals(List.of("zhangsan", "zhangsan"), runToCompletion(templateId, "5000"));
        assertEquals(List.of("zhangsan", "eve", "zhangsan"), runToCompletion(templateId, "6000"));
        assertEquals(List.of("zhangsan", "eve", "zhangsan", "zhangsan"),
                runToCompletion(templateId, "12000"));
        assertEquals(List.of("zhangsan", "eve", "zhangsan", "eve", "zhangsan"),
                runToCompletion(templateId, "16000"));
    }

    @Test
    void fourthLevelNestingAndIllegalConnectionsAreRejectedBeforeSave() throws Exception {
        saveDesignExpecting("第四层嵌套审批", nestedConditionDesign(4), FORM_PROPS,
                "条件分支最多嵌套三层");
        long valid = saveVisualTemplate("第四层发布拒绝审批", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """, FORM_PROPS);
        jdbcTemplate.update("UPDATE oa_process_template SET design_definition = ? WHERE id = ?",
                nestedConditionDesign(4), valid);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + valid)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("条件分支最多嵌套三层"));
        saveDesignExpecting("自由连线审批", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ],"edges":[{"from":"node_1","to":"node_1"}]}
                """, FORM_PROPS, "流程设计不允许自由连线、循环或跨分支跳转");
        saveDesignExpecting("循环连线审批", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"},"nextNodeId":"node_1"}
                ]}
                """, FORM_PROPS, "流程设计不允许自由连线、循环或跨分支跳转");
        saveDesignExpecting("跨分支跳转审批", """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"分流",
                   "branches":[
                     {"id":"branch_1","name":"一",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"1"}]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"甲",
                                "approver":{"sourceType":"DEPT_LEADER"}}]},
                     {"id":"branch_2","name":"二",
                      "groups":[{"conditions":[{"field":"amount","operator":"LT","value":"1"}]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"乙",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """, FORM_PROPS, "审批节点标识重复：node_1");
    }

    @Test
    void publishRejectsApprovalFreePathAndLocatesBranch() throws Exception {
        long templateId = saveVisualTemplate("无审批路径审批", """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"USER","targetId":5}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """, FORM_PROPS);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(
                        "存在从发起到结束没有审批节点的路径："
                                + "条件分支节点[金额分流]的分支[默认分支]"));
    }

    private static final String NESTED_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"}},
              {"id":"cond_1","type":"CONDITION","name":"金额分流",
               "branches":[
                 {"id":"branch_1","name":"超过 5000 元",
                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                  "nodes":[
                    {"id":"node_2","type":"APPROVAL","name":"财务初审",
                     "approver":{"sourceType":"USER","targetId":5}},
                    {"id":"cond_2","type":"CONDITION","name":"大额分流",
                     "branches":[
                       {"id":"branch_2","name":"超过 10000 元",
                        "groups":[{"conditions":[
                          {"field":"amount","operator":"GT","value":"10000"}]}],
                        "nodes":[
                          {"id":"node_3","type":"APPROVAL","name":"财务复核",
                           "approver":{"sourceType":"USER","targetId":3}},
                          {"id":"cond_3","type":"CONDITION","name":"特大额分流",
                           "branches":[
                             {"id":"branch_3","name":"超过 15000 元",
                              "groups":[{"conditions":[
                                {"field":"amount","operator":"GT","value":"15000"}]}],
                              "nodes":[
                                {"id":"node_4","type":"APPROVAL","name":"财务总监审批",
                                 "approver":{"sourceType":"USER","targetId":5}}
                              ]}
                           ],
                           "defaultBranch":{"id":"cond_3_default","name":"默认分支","nodes":[]}}
                        ]}
                     ],
                     "defaultBranch":{"id":"cond_2_default","name":"默认分支","nodes":[]}}
                  ]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}},
              {"id":"node_5","type":"APPROVAL","name":"归档终审",
               "approver":{"sourceType":"USER","targetId":3}}
            ]}
            """;

    private static String thresholdDesign(String firstValue, String secondValue) {
        return """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 %s 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"%s"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务总监审批",
                                "approver":{"sourceType":"USER","targetId":3}}]},
                     {"id":"branch_2","name":"超过 %s 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"%s"}]}],
                      "nodes":[{"id":"node_3","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"USER","targetId":5}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """.formatted(firstValue, firstValue, secondValue, secondValue);
    }

    private static String nestedConditionDesign(int depth) {
        String child = "{\"id\":\"node_1\",\"type\":\"APPROVAL\",\"name\":\"审批\","
                + "\"approver\":{\"sourceType\":\"DEPT_LEADER\"}}";
        for (int level = depth; level >= 1; level--) {
            String id = "cond_" + level;
            child = "{\"id\":\"" + id + "\",\"type\":\"CONDITION\",\"name\":\"第 " + level
                    + " 层分流\",\"branches\":[{\"id\":\"branch_" + level + "\",\"name\":\"层分支\","
                    + "\"groups\":[{\"conditions\":[{\"field\":\"amount\",\"operator\":\"GT\","
                    + "\"value\":\"" + (level * 1000) + "\"}]}],\"nodes\":[" + child
                    + "]}],\"defaultBranch\":{\"id\":\"" + id + "_default\",\"name\":\"默认分支\","
                    + "\"nodes\":[]}}";
        }
        return "{\"version\":1,\"nodes\":[" + child + "]}";
    }

    private long publishVisualTemplate(String name, String design, String formProps) throws Exception {
        long templateId = saveVisualTemplate(name, design, formProps);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return templateId;
    }

    private long saveVisualTemplate(String name, String design, String formProps) throws Exception {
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
        return jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
    }

    private void saveDesignExpecting(
            String name, String design, String formProps, String expectedMessage) throws Exception {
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
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(expectedMessage));
    }

    private List<String> runToCompletion(long templateId, String amount) {
        approval.startUp(lisi(), form(templateId, amount));
        List<String> sequence = new ArrayList<>();
        long processId = latestProcessId();
        for (int guard = 0; guard < 10 && processStatus(processId) != 审批通过; guard++) {
            SysUser actor = null;
            for (SysUser candidate : List.of(zhangsan(), eve())) {
                if (!pendingFor(candidate).stream()
                        .anyMatch(task -> processId == task.getId())) {
                    continue;
                }
                actor = candidate;
                break;
            }
            if (actor == null) {
                throw new AssertionError(amount + " 在第 " + sequence.size() + " 步没有待处理任务");
            }
            sequence.add(actor.getUsername());
            ProcessVo task = pendingFor(actor).stream()
                    .filter(item -> processId == item.getId())
                    .findFirst()
                    .orElseThrow();
            ApprovalVo decision = new ApprovalVo();
            decision.setProcessId(task.getId());
            decision.setTaskId(task.getTaskId());
            decision.setStatus(1);
            approval.approve(actor, decision);
        }
        assertEquals(审批通过, processStatus(processId), amount + " 应审批通过");
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", processId);
        return sequence;
    }

    private void approvePending(SysUser approver, Long processId) {
        ProcessVo task = pendingFor(approver).stream()
                .filter(item -> item.getId().equals(processId))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "未找到 " + approver.getUsername() + " 对审批 " + processId + " 的待处理任务"));
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(task.getId());
        decision.setTaskId(task.getTaskId());
        decision.setStatus(1);
        approval.approve(approver, decision);
    }

    private List<ProcessVo> pendingFor(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 20), user).getRecords();
    }

    private int processStatus(Long processId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        return status == null ? -99 : status;
    }

    private Long latestProcessId() {
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM oa_process", Long.class);
    }

    private ProcessFormVo form(long templateId, String amount) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"amount\":\"" + amount + "\"}}");
        return form;
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
    }

    private static SysUser lisi() {
        return user(4L, "lisi", "李四");
    }

    private static SysUser zhangsan() {
        return user(3L, "zhangsan", "张三");
    }

    private static SysUser eve() {
        return user(5L, "eve", "小叶");
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }
}
