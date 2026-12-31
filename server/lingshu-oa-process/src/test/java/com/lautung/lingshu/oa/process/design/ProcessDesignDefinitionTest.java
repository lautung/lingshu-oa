package com.lautung.lingshu.oa.process.design;

import com.lautung.lingshu.oa.process.design.condition.ConditionFieldCatalog;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionOperator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 可视化设计定义的保存/发布结构校验（#572）。 */
class ProcessDesignDefinitionTest {

    @Test
    void rejectsDuplicateDefaultBranchId() {
        assertEquals("条件分支标识重复：branch_1",
                saveError(CONDITION_DESIGN.replace("cond_1_default", "branch_1")));
    }

    @Test
    void parsesApprovalNodesAndAllowsIncompleteApproverOnSave() {
        List<ProcessDesignDefinition.Node> nodes = ProcessDesignDefinition.parseForSave("""
                {
                  "version": 1,
                  "nodes": [
                    {"id":"node_1","type":"APPROVAL","name":"部门审批",
                     "approver":{"sourceType":"DEPT_LEADER"},"position":{"x":120,"y":0}},
                    {"id":"node_2","type":"APPROVAL","name":"财务审批",
                     "approver":{"sourceType":"ROLE","targetId":7}},
                    {"id":"node_3","type":"APPROVAL","name":"待配置"}
                  ],
                  "futureField": {"kept": true}
                }
                """);

        assertEquals(3, nodes.size());
        assertEquals("node_1", nodes.get(0).id());
        assertEquals("部门审批", nodes.get(0).name());
        assertEquals(new ProcessDesignDefinition.Approver("DEPT_LEADER", null), nodes.get(0).approver());
        assertEquals(120.0, nodes.get(0).x());
        assertEquals(7L, nodes.get(1).approver().targetId());
        assertNull(nodes.get(2).approver().sourceType());
    }

    @Test
    void saveAllowsBlankFlowButRejectsBrokenStructure() {
        assertTrue(ProcessDesignDefinition.parseForSave("{\"version\":1,\"nodes\":[]}").isEmpty());

        assertEquals("流程设计定义不能为空", saveError(null));
        assertEquals("流程设计定义不能为空", saveError("  "));
        assertEquals("流程设计定义无法解析", saveError("{broken"));
        assertEquals("流程设计定义必须为 JSON 对象", saveError("[]"));
        assertEquals("不支持的流程设计定义版本", saveError("{\"version\":2,\"nodes\":[]}"));
        assertEquals("流程设计定义缺少 nodes 数组", saveError("{\"version\":1}"));
        assertEquals("审批节点标识重复：node_1", saveError("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"一"},
                  {"id":"node_1","type":"APPROVAL","name":"二"}
                ]}
                """));
        assertEquals("审批节点名称不能为空",
                saveError("{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"APPROVAL\",\"name\":\" \"}]}"));
        assertEquals("不支持的节点类型",
                saveError("{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"SCRIPT\",\"name\":\"一\"}]}"));
        assertEquals("审批节点标识无效",
                saveError("{\"version\":1,\"nodes\":[{\"id\":\"1-bad\",\"type\":\"APPROVAL\",\"name\":\"一\"}]}"));
        assertEquals("审批节点[一]的审批人来源无效", saveError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"一",
                  "approver":{"sourceType":"MAGIC"}}]}
                """));
    }

    @Test
    void publishRequiresAtLeastOneNodeAndCompleteApprover() {
        assertEquals("流程至少需要一个审批节点",
                publishError("{\"version\":1,\"nodes\":[]}"));
        assertEquals("审批节点[部门审批]缺少审批人来源", publishError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"部门审批"}]}
                """));
        assertEquals("审批节点[角色审批]缺少角色目标", publishError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"角色审批",
                  "approver":{"sourceType":"ROLE"}}]}
                """));
        List<ProcessDesignDefinition.Node> nodes = ProcessDesignDefinition.requirePublishable("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"node_2","type":"APPROVAL","name":"岗位审批",
                   "approver":{"sourceType":"POST","targetId":"5"}}
                ]}
                """);
        assertEquals(2, nodes.size());
        assertEquals(5L, nodes.get(1).approver().targetId());
    }

    @Test
    void parsesNodeSelfApprovalPolicyWithDefaultDenyAndValidatesTransferTarget() {
        List<ProcessDesignDefinition.Node> nodes = ProcessDesignDefinition.parseForSave("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"默认禁止",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"允许自审",
                   "approver":{"sourceType":"DEPT_LEADER"},
                   "selfApproval":{"mode":"ALLOW"}},
                  {"id":"node_3","type":"APPROVAL","name":"转交",
                   "approver":{"sourceType":"ROLE","targetId":7},
                   "selfApproval":{"mode":"TRANSFER","transferUser":4}}
                ]}
                """);
        assertEquals("DENY", nodes.get(0).selfApproval().mode());
        assertEquals("ALLOW", nodes.get(1).selfApproval().mode());
        assertEquals("TRANSFER", nodes.get(2).selfApproval().mode());
        assertEquals(4L, nodes.get(2).selfApproval().transferUser());

        assertEquals("审批节点[坏策略]的自审策略无效", saveError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"坏策略",
                  "approver":{"sourceType":"DEPT_LEADER"},"selfApproval":{"mode":"MAGIC"}}]}
                """));
        assertEquals("审批节点[坏转交人]的转交人无效", saveError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"坏转交人",
                  "approver":{"sourceType":"DEPT_LEADER"},"selfApproval":{"mode":"TRANSFER","transferUser":0}}]}
                """));

        assertEquals("审批节点[指定人员审批]缺少指定人员目标", publishError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"指定人员审批",
                  "approver":{"sourceType":"USER"}}]}
                """));
        assertEquals("审批节点[缺转交人]缺少转交人", publishError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"缺转交人",
                  "approver":{"sourceType":"DEPT_LEADER"},
                  "selfApproval":{"mode":"TRANSFER"}}]}
                """));
        List<ProcessDesignDefinition.Node> publishable = ProcessDesignDefinition.requirePublishable("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"指定人员审批",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"转交审批",
                   "approver":{"sourceType":"DEPT_LEADER"},
                   "selfApproval":{"mode":"TRANSFER","transferUser":4}}
                ]}
                """);
        assertEquals(2, publishable.size());
    }

    @Test
    void parsesOptionalBackupApproverAndValidatesItAtPublish() {
        List<ProcessDesignDefinition.Node> nodes = ProcessDesignDefinition.parseForSave("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"主审",
                   "approver":{"sourceType":"DEPT_LEADER"},
                   "backupApprover":{"sourceType":"ROLE","targetId":7}},
                  {"id":"node_2","type":"APPROVAL","name":"无备用",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        assertEquals(new ProcessDesignDefinition.Approver("ROLE", 7L), nodes.get(0).backupApprover());
        assertTrue(nodes.get(0).hasBackupApprover());
        assertNull(nodes.get(1).backupApprover());

        assertEquals("审批节点[备用缺目标]的备用审批人缺少角色目标", publishError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"备用缺目标",
                  "approver":{"sourceType":"DEPT_LEADER"},
                  "backupApprover":{"sourceType":"ROLE"}}]}
                """));
        assertEquals("审批节点[备用来源无效]的备用审批人来源无效", saveError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"备用来源无效",
                  "approver":{"sourceType":"DEPT_LEADER"},
                  "backupApprover":{"sourceType":"MAGIC"}}]}
                """));
        assertEquals("审批节点[备用负责人带目标]的备用审批人：部门负责人来源按发起人所在部门解析，不指定目标",
                saveError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"备用负责人带目标",
                  "approver":{"sourceType":"DEPT_LEADER"},
                  "backupApprover":{"sourceType":"DEPT_LEADER","targetId":3}}]}
                """));
        List<ProcessDesignDefinition.Node> publishable = ProcessDesignDefinition.requirePublishable("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"主审",
                  "approver":{"sourceType":"DEPT_LEADER"},
                  "backupApprover":{"sourceType":"USER","targetId":3}}]}
                """);
        assertEquals(3L, publishable.get(0).backupApprover().targetId());
    }

    @Test
    void parsesApprovalModeDefaultingToOrAndAcceptsCountersign() {
        List<ProcessDesignDefinition.Node> nodes = ProcessDesignDefinition.parseForSave("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"默认或签",
                   "approver":{"sourceType":"ROLE","targetId":7}},
                  {"id":"node_2","type":"APPROVAL","name":"全员会签",
                   "approver":{"sourceType":"ROLE","targetId":8},
                   "approvalMode":"COUNTERSIGN"}
                ]}
                """);
        assertEquals("OR", nodes.get(0).approvalMode());
        assertEquals("COUNTERSIGN", nodes.get(1).approvalMode());

        assertEquals("审批节点[坏方式]的审批方式无效", saveError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"坏方式",
                  "approver":{"sourceType":"DEPT_LEADER"},"approvalMode":"MAJORITY"}]}
                """));
        assertEquals("审批节点[空方式]的审批方式无效", saveError("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"空方式",
                  "approver":{"sourceType":"DEPT_LEADER"},"approvalMode":" "}]}
                """));
        List<ProcessDesignDefinition.Node> publishable = ProcessDesignDefinition.requirePublishable("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"全员会签",
                  "approver":{"sourceType":"DEPT_LEADER"},"approvalMode":"COUNTERSIGN"}]}
                """);
        assertEquals("COUNTERSIGN", publishable.get(0).approvalMode());
    }

    @Test
    void enforcesNameLengthLimitOf200CodePointsForNodesAndBranches() {
        String ok = "审".repeat(200);
        String over = "审".repeat(201);
        String emoji200 = "😀".repeat(200);
        String emoji201 = "😀".repeat(201);

        assertEquals("审批节点名称过长（最多 200 个字符）", saveError(approvalDesign(over)));
        assertEquals("审批节点名称过长（最多 200 个字符）", saveError(approvalDesign(emoji201)));
        assertEquals("审批节点名称过长（最多 200 个字符）", publishError(approvalDesign(over)));
        assertEquals(ok, ProcessDesignDefinition.parseForSave(approvalDesign(ok)).get(0).name());
        String emojiName = ProcessDesignDefinition.parseForSave(approvalDesign(emoji200)).get(0).name();
        assertEquals(200, emojiName.codePointCount(0, emojiName.length()));
        assertEquals(1, ProcessDesignDefinition.requirePublishable(approvalDesign(ok)).size());

        assertEquals("条件分支节点名称过长（最多 200 个字符）",
                saveError(conditionDesign(over, "正常分支", "默认分支")));
        assertEquals("条件分支节点名称过长（最多 200 个字符）",
                publishError(conditionDesign(over, "正常分支", "默认分支")));
        assertEquals("条件分支节点[金额分流]的分支[branch_1]名称过长（最多 200 个字符）",
                saveError(conditionDesign("金额分流", over, "默认分支")));
        assertEquals("条件分支节点[金额分流]的默认分支[cond_1_default]名称过长（最多 200 个字符）",
                saveError(conditionDesign("金额分流", "正常分支", over)));
        assertEquals(1, ProcessDesignDefinition.parseForSaveModel(
                conditionDesign(ok, ok, ok)).nodes().size());
    }

    @Test
    void rejectsDeptLeaderApproverWithTargetIdConsistently() {
        String design = "{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"APPROVAL\","
                + "\"name\":\"部门审批\",\"approver\":{\"sourceType\":\"DEPT_LEADER\",\"targetId\":3}}]}";
        assertEquals("部门负责人来源按发起人所在部门解析，不指定目标", saveError(design));
        assertEquals("部门负责人来源按发起人所在部门解析，不指定目标", publishError(design));
        assertEquals(1, ProcessDesignDefinition.requirePublishable(approvalDesign("部门审批")).size());
    }

    @Test
    void acceptsOldAndNewDeptLeaderSourcesWithoutTargetAndRejectsTarget() {
        assertEquals(2, ProcessDesignDefinition.requirePublishable("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"原部门负责人审批",
                   "approver":{"sourceType":"OLD_DEPT_LEADER"}},
                  {"id":"node_2","type":"APPROVAL","name":"目标部门负责人审批",
                   "approver":{"sourceType":"NEW_DEPT_LEADER"}}
                ]}
                """).size());

        String oldWithTarget = "{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"APPROVAL\","
                + "\"name\":\"原部门审批\",\"approver\":{\"sourceType\":\"OLD_DEPT_LEADER\",\"targetId\":3}}]}";
        assertEquals("原部门负责人来源按员工原部门解析，不指定目标", saveError(oldWithTarget));
        assertEquals("原部门负责人来源按员工原部门解析，不指定目标", publishError(oldWithTarget));

        String newWithTarget = "{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"APPROVAL\","
                + "\"name\":\"目标部门审批\",\"approver\":{\"sourceType\":\"NEW_DEPT_LEADER\",\"targetId\":3}}]}";
        assertEquals("目标部门负责人来源按目标部门解析，不指定目标", saveError(newWithTarget));
        assertEquals("目标部门负责人来源按目标部门解析，不指定目标", publishError(newWithTarget));
    }

    private static String approvalDesign(String name) {
        return "{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"APPROVAL\",\"name\":\""
                + name + "\",\"approver\":{\"sourceType\":\"DEPT_LEADER\"}}]}";
    }

    private static String conditionDesign(String conditionName, String branchName, String defaultName) {
        return "{\"version\":1,\"nodes\":[{\"id\":\"cond_1\",\"type\":\"CONDITION\",\"name\":\""
                + conditionName
                + "\",\"branches\":[{\"id\":\"branch_1\",\"name\":\"" + branchName
                + "\",\"groups\":[{\"conditions\":[]}],\"nodes\":[]}],"
                + "\"defaultBranch\":{\"id\":\"cond_1_default\",\"name\":\"" + defaultName
                + "\",\"nodes\":[]}}]}";
    }

    private static final String CONDITION_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"}},
              {"id":"cond_1","type":"CONDITION","name":"金额分流",
               "branches":[
                 {"id":"branch_1","name":"超过 5000 元加审",
                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                            "approver":{"sourceType":"ROLE","targetId":821}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
            ]}
            """;
    private static final String FORM_PROPS = """
            [{"type":"inputNumber","field":"amount","title":"报销金额","props":{"precision":2}}]
            """;
    private static final String PARALLEL_DESIGN = """
            {"version":1,"nodes":[
              {"id":"par_1","type":"PARALLEL","name":"部门并行",
               "paths":[
                 {"id":"path_1","name":"财务路径","nodes":[
                   {"id":"node_1","type":"APPROVAL","name":"财务审批",
                    "approver":{"sourceType":"DEPT_LEADER"}},
                   {"id":"cond_1","type":"CONDITION","name":"金额加审",
                    "branches":[
                      {"id":"branch_1","name":"大额",
                       "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                       "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务总监审批",
                                 "approver":{"sourceType":"ROLE","targetId":821},
                                 "approvalMode":"COUNTERSIGN"}]}
                    ],
                    "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}]},
                 {"id":"path_2","name":"行政路径","nodes":[
                   {"id":"node_3","type":"APPROVAL","name":"行政审批",
                    "approver":{"sourceType":"DEPT_LEADER"}}]}
               ]},
              {"id":"node_4","type":"APPROVAL","name":"汇合后公共审批",
               "approver":{"sourceType":"DEPT_LEADER"}}
            ]}
            """;
    private static final String PARALLEL_WITH_CONDITION_DESIGN = """
            {"version":1,"nodes":[
              {"id":"par_1","type":"PARALLEL","name":"部门并行",
               "paths":[
                 {"id":"path_1","name":"财务路径","nodes":[
                   {"id":"node_1","type":"APPROVAL","name":"财务审批",
                    "approver":{"sourceType":"DEPT_LEADER"}},
                   {"id":"cond_1","type":"CONDITION","name":"金额加审",
                    "branches":[
                      {"id":"branch_1","name":"大额",
                       "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                       "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务总监审批",
                                 "approver":{"sourceType":"ROLE","targetId":821}}]}
                    ],
                    "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}]},
                 {"id":"path_2","name":"行政路径","nodes":[
                   {"id":"node_3","type":"APPROVAL","name":"行政审批",
                    "approver":{"sourceType":"DEPT_LEADER"}}]}
               ]}
            ]}
            """;

    @Test
    void parsesConditionBranchesWithDefaultBranchAndFlattensApprovals() {
        ProcessDesignDefinition.Definition definition =
                ProcessDesignDefinition.parseForSaveModel(CONDITION_DESIGN);
        assertEquals(2, definition.nodes().size());
        ProcessDesignDefinition.ConditionNode condition =
                (ProcessDesignDefinition.ConditionNode) definition.nodes().get(1);
        assertEquals("cond_1", condition.id());
        assertEquals(1, condition.branches().size());
        assertEquals("branch_1", condition.branches().get(0).id());
        assertEquals("cond_1_default", condition.defaultBranch().id());
        assertEquals(2, ProcessDesignDefinition.approvalNodes(definition.nodes()).size());

        List<com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules> rules =
                ProcessDesignDefinition.conditionRules(definition);
        assertEquals(1, rules.size());
        assertEquals("cond_1_default", rules.get(0).defaultBranchId());
        assertEquals("amount", rules.get(0).branches().get(0).groups().get(0).conditions().get(0).field());
    }

    @Test
    void saveAllowsIncompleteConditionButPublishValidatesFieldsDefaultAndThreshold() {
        // 保存允许条件未填完（未选字段/比较方式/阈值）。
        assertTrue(ProcessDesignDefinition.parseForSaveModel("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批","approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"未完成条件",
                   "branches":[{"id":"branch_1","name":"","groups":[{"conditions":[{}]}],"nodes":[]}],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """).nodes().size() == 2);
        var catalog = ConditionFieldCatalog.fromFormProps(FORM_PROPS);

        assertEquals("条件分支节点[金额分流]缺少默认分支",
                publishConditionError(CONDITION_DESIGN.replace(
                        "\"defaultBranch\":{\"id\":\"cond_1_default\",\"name\":\"默认分支\",\"nodes\":[]}",
                        "\"defaultBranch\":null"), catalog));
        assertEquals("条件字段[other]不存在", publishConditionError(CONDITION_DESIGN.replace(
                "\"field\":\"amount\"", "\"field\":\"other\""), catalog));
        assertEquals("条件分支[超过 5000 元加审]缺少区间上限", publishConditionError(CONDITION_DESIGN.replace(
                "\"operator\":\"GT\"", "\"operator\":\"BETWEEN\""), catalog));
        assertEquals("条件字段[报销金额]判断阈值无效", publishConditionError(CONDITION_DESIGN.replace(
                "\"value\":\"5000\"", "\"value\":\"abc\""), catalog));

        ProcessDesignDefinition.Definition publishable =
                ProcessDesignDefinition.requirePublishable(CONDITION_DESIGN, catalog);
        assertEquals(2, ProcessDesignDefinition.approvalNodes(publishable.nodes()).size());
    }

    private static String publishConditionError(
            String json, List<com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition> catalog) {
        return assertThrows(IllegalArgumentException.class,
                () -> ProcessDesignDefinition.requirePublishable(json, catalog)).getMessage();
    }

    private static String saveError(String json) {
        return assertThrows(IllegalArgumentException.class,
                () -> ProcessDesignDefinition.parseForSave(json)).getMessage();
    }

    private static String publishError(String json) {
        return assertThrows(IllegalArgumentException.class,
                () -> ProcessDesignDefinition.requirePublishable(json)).getMessage();
    }

    @Test
    void publishValidatesDeptAndUserMembershipThresholds() {
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"组织分流",
                   "branches":[
                     {"id":"branch_1","name":"指定部门",
                      "groups":[{"conditions":[{"field":"applicantDeptId","operator":"IN","value":"801,802"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"部门复核",
                                "approver":{"sourceType":"DEPT_LEADER"}}]},
                     {"id":"branch_2","name":"非指定人员",
                      "groups":[{"conditions":[{"field":"applicantId","operator":"NOT_IN","value":"5"}]}],
                      "nodes":[]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        var catalog = List.of(
                com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition.of(
                        "applicantDeptId", "申请部门",
                        com.lautung.lingshu.oa.process.design.condition.ConditionFieldType.DEPT),
                com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition.of(
                        "applicantId", "申请人",
                        com.lautung.lingshu.oa.process.design.condition.ConditionFieldType.USER));

        assertEquals(2, ProcessDesignDefinition.approvalNodes(
                ProcessDesignDefinition.requirePublishable(design, catalog).nodes()).size());
        assertEquals("条件分支[指定部门]缺少判断阈值", publishConditionError(
                design.replace("\"value\":\"801,802\"", "\"value\":\"\""), catalog));
        assertEquals("条件字段[申请部门]判断阈值无效", publishConditionError(
                design.replace("\"value\":\"801,802\"", "\"value\":\"dept-x\""), catalog));
        assertEquals("条件字段[申请部门]的比较方式无效", publishConditionError(
                design.replace("\"operator\":\"IN\"", "\"operator\":\"GT\""), catalog));
    }

    @Test
    void publishValidatesOptionMultiBooleanDateAndTextThresholds() {
        List<com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition> catalog = List.of(
                com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition.of(
                        "level", "级别",
                        com.lautung.lingshu.oa.process.design.condition.ConditionFieldType.OPTION),
                com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition.of(
                        "tags", "标签",
                        com.lautung.lingshu.oa.process.design.condition.ConditionFieldType.MULTI_OPTION),
                com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition.of(
                        "urgent", "加急",
                        com.lautung.lingshu.oa.process.design.condition.ConditionFieldType.BOOLEAN),
                com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition.of(
                        "needDate", "需要日期",
                        com.lautung.lingshu.oa.process.design.condition.ConditionFieldType.DATE),
                com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition.of(
                        "reason", "事由",
                        com.lautung.lingshu.oa.process.design.condition.ConditionFieldType.TEXT));
        String template = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"综合分流",
                   "branches":[
                     {"id":"branch_1","name":"综合条件",
                      "groups":[{"conditions":[
                        {"field":"level","operator":"ONE_OF","value":"normal,vip"},
                        {"field":"tags","operator":"CONTAINS_ALL","value":"ot,trip"},
                        {"field":"urgent","operator":"IS_TRUE"},
                        {"field":"needDate","operator":"BETWEEN","value":"2026-03-01","valueTo":"2026-03-31"},
                        {"field":"reason","operator":"IS_EMPTY"}
                      ]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"复核",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        assertEquals(2, ProcessDesignDefinition.approvalNodes(
                ProcessDesignDefinition.requirePublishable(template, catalog).nodes()).size());
        String jsonArrayThresholds = template
                .replace("\"value\":\"normal,vip\"", "\"value\":\"[\\\"New York\\\",\\\"A,B\\\"]\"")
                .replace("\"value\":\"ot,trip\"", "\"value\":\"[\\\"A,B; C\\\",\\\"say \\\\\\\"hi\\\\\\\"\\\"]\"");
        assertEquals(2, ProcessDesignDefinition.approvalNodes(
                ProcessDesignDefinition.requirePublishable(jsonArrayThresholds, catalog).nodes()).size());
        assertEquals("条件字段[级别]判断阈值无效", publishConditionError(
                template.replace("\"value\":\"normal,vip\"", "\"value\":\"[\\\"\\\",\\\"vip\\\"]\""), catalog));
        assertEquals("条件分支[综合条件]缺少判断阈值", publishConditionError(
                template.replace("\"value\":\"normal,vip\"", "\"value\":\"[]\""), catalog));
        assertEquals("条件分支[综合条件]缺少判断阈值", publishConditionError(
                template.replace("\"field\":\"level\",\"operator\":\"ONE_OF\",\"value\":\"normal,vip\"",
                        "\"field\":\"level\",\"operator\":\"ONE_OF\",\"value\":\"\""), catalog));
        assertEquals("条件分支[综合条件]缺少判断阈值", publishConditionError(
                template.replace("\"value\":\"ot,trip\"", "\"value\":\" , \""), catalog));
        assertEquals("条件字段[级别]的比较方式无效", publishConditionError(
                template.replace("\"operator\":\"ONE_OF\"", "\"operator\":\"GT\""), catalog));
        assertEquals("条件分支[综合条件]缺少区间上限", publishConditionError(
                template.replace("\"value\":\"2026-03-01\",\"valueTo\":\"2026-03-31\"",
                        "\"value\":\"2026-03-01\""), catalog));
        assertEquals("条件字段[需要日期]判断阈值无效", publishConditionError(
                template.replace("\"value\":\"2026-03-01\"", "\"value\":\"2026-02-30\""), catalog));
        assertEquals("条件字段[需要日期]区间下限不能大于上限", publishConditionError(
                template.replace("\"value\":\"2026-03-01\",\"valueTo\":\"2026-03-31\"",
                        "\"value\":\"2026-04-01\",\"valueTo\":\"2026-03-31\""), catalog));
        assertEquals("条件分支[综合条件]缺少判断阈值", publishConditionError(
                template.replace("\"field\":\"reason\",\"operator\":\"IS_EMPTY\"",
                        "\"field\":\"reason\",\"operator\":\"EQ\""), catalog));

        List<com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition> amountCatalog = List.of(
                com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition.of(
                        "amount", "报销金额",
                        com.lautung.lingshu.oa.process.design.condition.ConditionFieldType.AMOUNT));
        assertEquals("条件字段[报销金额]判断阈值无效", publishConditionError("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"大额",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"1e100000"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"复核",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """, amountCatalog));
    }

    @Test
    void parsesParallelPathsAndFlattensApprovalsWithMembership() {
        ProcessDesignDefinition.Definition definition =
                ProcessDesignDefinition.parseForSaveModel(PARALLEL_DESIGN);
        assertEquals(2, definition.nodes().size());
        ProcessDesignDefinition.ParallelNode parallel =
                (ProcessDesignDefinition.ParallelNode) definition.nodes().get(0);
        assertEquals("par_1", parallel.id());
        assertEquals("部门并行", parallel.name());
        assertEquals(2, parallel.paths().size());
        assertEquals("path_1", parallel.paths().get(0).id());
        assertEquals("财务路径", parallel.paths().get(0).name());
        assertEquals(2, parallel.paths().get(0).nodes().size());
        assertEquals("path_2", parallel.paths().get(1).id());
        assertEquals(1, parallel.paths().get(1).nodes().size());

        List<ProcessDesignDefinition.Node> approvals =
                ProcessDesignDefinition.approvalNodes(definition.nodes());
        assertEquals(4, approvals.size());
        assertEquals("node_1", approvals.get(0).id());
        assertEquals("node_2", approvals.get(1).id());
        assertEquals("node_3", approvals.get(2).id());
        assertEquals("node_4", ProcessDesignDefinition.parseForSave(PARALLEL_DESIGN).get(3).id());

        var memberships = ProcessDesignDefinition.parallelMemberships(definition);
        assertEquals(3, memberships.size());
        ProcessDesignDefinition.ParallelMembership first = memberships.get("node_1");
        assertEquals("par_1", first.parallelNodeId());
        assertEquals("部门并行", first.parallelNodeName());
        assertEquals("path_1", first.pathId());
        assertEquals("财务路径", first.pathName());
        assertEquals("path_2", memberships.get("node_3").pathId());
        assertNull(memberships.get("node_4"), "并行节点之后的公共节点不属于并行路径");
    }

    @Test
    void rejectsNestedParallelAndValidatesParallelPublishStructure() {
        assertEquals("不支持嵌套并行：并行节点只能位于流程顶层", saveError("""
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"分流",
                   "branches":[{"id":"branch_1","name":"分支",
                     "groups":[{"conditions":[]}],
                     "nodes":[{"id":"par_1","type":"PARALLEL","name":"嵌套并行",
                       "paths":[{"id":"path_1","name":"甲","nodes":[]}]}]}],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """));
        assertEquals("不支持嵌套并行：并行节点只能位于流程顶层", saveError("""
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"外层并行",
                   "paths":[{"id":"path_1","name":"甲","nodes":[
                     {"id":"par_2","type":"PARALLEL","name":"内层并行",
                      "paths":[{"id":"path_2","name":"乙","nodes":[]}]}]}]}
                ]}
                """));

        assertEquals("并行节点[部门并行]至少需要两条路径", publishError("""
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行",
                   "paths":[{"id":"path_1","name":"财务路径","nodes":[
                     {"id":"node_1","type":"APPROVAL","name":"财务审批",
                      "approver":{"sourceType":"DEPT_LEADER"}}]}]}
                ]}
                """));
        assertEquals("并行路径名称不能为空", publishError("""
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行",
                   "paths":[
                     {"id":"path_1","name":"","nodes":[
                       {"id":"node_1","type":"APPROVAL","name":"财务审批",
                        "approver":{"sourceType":"DEPT_LEADER"}}]},
                     {"id":"path_2","name":"行政路径","nodes":[
                       {"id":"node_2","type":"APPROVAL","name":"行政审批",
                        "approver":{"sourceType":"DEPT_LEADER"}}]}]}
                ]}
                """));
        assertEquals("并行节点[部门并行]的路径[行政路径]缺少审批节点", publishError("""
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行",
                   "paths":[
                     {"id":"path_1","name":"财务路径","nodes":[
                       {"id":"node_1","type":"APPROVAL","name":"财务审批",
                        "approver":{"sourceType":"DEPT_LEADER"}}]},
                     {"id":"path_2","name":"行政路径","nodes":[]}]}
                ]}
                """));
        assertEquals("审批节点[财务审批]缺少审批人来源", publishError("""
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行",
                   "paths":[
                     {"id":"path_1","name":"财务路径","nodes":[
                       {"id":"node_1","type":"APPROVAL","name":"财务审批"}]},
                     {"id":"path_2","name":"行政路径","nodes":[
                       {"id":"node_2","type":"APPROVAL","name":"行政审批",
                        "approver":{"sourceType":"DEPT_LEADER"}}]}]}
                ]}
                """));

        ProcessDesignDefinition.Definition publishable =
                ProcessDesignDefinition.requirePublishable(PARALLEL_DESIGN,
                        ConditionFieldCatalog.fromFormProps(FORM_PROPS));
        assertEquals(4, ProcessDesignDefinition.approvalNodes(publishable.nodes()).size());
        assertEquals(1, ProcessDesignDefinition.conditionRules(publishable).size());
    }

    @Test
    void publishAllowsConditionInsideParallelPathWithDefaultBranch() {
        ProcessDesignDefinition.Definition definition =
                ProcessDesignDefinition.requirePublishable(PARALLEL_WITH_CONDITION_DESIGN,
                        ConditionFieldCatalog.fromFormProps(FORM_PROPS));
        assertEquals(3, ProcessDesignDefinition.approvalNodes(definition.nodes()).size());
    }

    @Test
    void publishAllowsParallelPathStartingWithConditionDefaultBranchEmptyWhileOtherPathHasApproval() {
        // 评审 5107757318：path_1 默认分支为空（该路径本身可无审批），但 path_2 含无条件审批，
        // 并行路径同时执行（合取）→ 每次执行都经过审批，不得误判存在无审批路径。
        ProcessDesignDefinition.Definition definition =
                ProcessDesignDefinition.requirePublishable("""
                        {"version":1,"nodes":[
                          {"id":"par_1","type":"PARALLEL","name":"部门并行",
                           "paths":[
                             {"id":"path_1","name":"财务路径","nodes":[
                               {"id":"cond_1","type":"CONDITION","name":"金额加审",
                                "branches":[
                                  {"id":"branch_1","name":"大额",
                                   "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                                   "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务总监审批",
                                             "approver":{"sourceType":"DEPT_LEADER"}}]}
                                ],
                                "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}]},
                             {"id":"path_2","name":"行政路径","nodes":[
                               {"id":"node_2","type":"APPROVAL","name":"行政审批",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                           ]}
                        ]}
                        """, ConditionFieldCatalog.fromFormProps(FORM_PROPS));
        assertEquals(2, ProcessDesignDefinition.approvalNodes(definition.nodes()).size());

        // 两条路径均可无审批且尾段无审批 → 仍判存在无审批路径并阻断发布。
        java.util.Optional<ProcessDesignDefinition.ApprovalPathProblem> problem =
                ProcessDesignDefinition.approvalFreePath(ProcessDesignDefinition.parseForSaveModel("""
                        {"version":1,"nodes":[
                          {"id":"par_1","type":"PARALLEL","name":"部门并行",
                           "paths":[
                             {"id":"path_1","name":"财务路径","nodes":[
                               {"id":"cond_1","type":"CONDITION","name":"金额加审",
                                "branches":[
                                  {"id":"branch_1","name":"大额",
                                   "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                                   "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务总监审批",
                                             "approver":{"sourceType":"DEPT_LEADER"}}]}
                                ],
                                "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}]},
                             {"id":"path_2","name":"行政路径","nodes":[
                               {"id":"cond_2","type":"CONDITION","name":"行政分流",
                                "branches":[
                                  {"id":"branch_2","name":"大额",
                                   "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                                   "nodes":[{"id":"node_2","type":"APPROVAL","name":"行政审批",
                                             "approver":{"sourceType":"DEPT_LEADER"}}]}
                                ],
                                "defaultBranch":{"id":"cond_2_default","name":"默认分支","nodes":[]}}]}
                           ]}
                        ]}
                        """));
        assertTrue(problem.isPresent());
        assertTrue(problem.get().message().contains("存在从发起到结束没有审批节点的路径"));
    }

    @Test
    void parsesOptionalNodeTimeLimitHoursAndRejectsInvalidValues() {
        List<ProcessDesignDefinition.Node> nodes = ProcessDesignDefinition.parseForSave("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"十二小时","timeLimitHours":12,
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"二十四小时","timeLimitHours":24,
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_3","type":"APPROVAL","name":"四十八小时","timeLimitHours":48,
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_4","type":"APPROVAL","name":"自定义","timeLimitHours":6,
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_5","type":"APPROVAL","name":"不限时",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        assertEquals(12, nodes.get(0).timeLimitHours());
        assertEquals(24, nodes.get(1).timeLimitHours());
        assertEquals(48, nodes.get(2).timeLimitHours());
        assertEquals(6, nodes.get(3).timeLimitHours());
        assertNull(nodes.get(4).timeLimitHours());
        assertEquals(ProcessDesignDefinition.MAX_TIME_LIMIT_HOURS, ProcessDesignDefinition.parseForSave("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"上限",
                  "timeLimitHours":%d,"approver":{"sourceType":"USER","targetId":3}}]}
                """.formatted(ProcessDesignDefinition.MAX_TIME_LIMIT_HOURS)).get(0).timeLimitHours());

        for (String bad : List.of("0", "-1", "1.5", "\"abc\"", "8761")) {
            assertEquals("审批节点[坏时限]的办理时限无效", saveError("""
                    {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"坏时限",
                      "timeLimitHours":%s,"approver":{"sourceType":"USER","targetId":3}}]}
                    """.formatted(bad)), bad);
        }
        // 发布/模拟共用的 validateApprover 同口径拒绝构造出的非法时限。
        ProcessDesignDefinition.Node invalid = ProcessDesignDefinition.Node.builder(
                        "node_1", "坏时限", new ProcessDesignDefinition.Approver("USER", 3L), 0, 0)
                .timeLimitHours(0)
                .build();
        assertThrows(IllegalArgumentException.class,
                () -> ProcessDesignDefinition.validateApprover(invalid));
    }

    @Test
    void publishRespectsFieldDeclaredOperators() {
        ConditionFieldDefinition restricted = ConditionFieldDefinition.of(
                "expenseTypes", "任一费用类型", ConditionFieldType.MULTI_OPTION,
                List.of(ConditionOperator.CONTAINS_ANY),
                List.of(new ConditionFieldDefinition.Option("交通", "1"),
                        new ConditionFieldDefinition.Option("餐饮", "2")));
        String template = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"费用类型分流",
                   "branches":[
                     {"id":"branch_1","name":"任一费用类型",
                      "groups":[{"conditions":[{"field":"expenseTypes","operator":"%s","value":"1,2"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"复核",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        assertEquals(2, ProcessDesignDefinition.approvalNodes(
                ProcessDesignDefinition.requirePublishable(
                        template.formatted("CONTAINS_ANY"), List.of(restricted)).nodes()).size());
        assertEquals("条件字段[任一费用类型]的比较方式无效", publishConditionError(
                template.formatted("CONTAINS_ALL"), List.of(restricted)));
    }
}
