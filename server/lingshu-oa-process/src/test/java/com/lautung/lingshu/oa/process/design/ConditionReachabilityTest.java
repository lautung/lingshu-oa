package com.lautung.lingshu.oa.process.design;

import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 嵌套分支与流程结构校验（#579，ADR 0092）：不可达、部分重叠、无审批路径与非法连线拒绝。 */
class ConditionReachabilityTest {

    private static final List<ConditionFieldDefinition> AMOUNT_CATALOG = List.of(
            ConditionFieldDefinition.of("amount", "报销金额", ConditionFieldType.AMOUNT));
    private static final List<ConditionFieldDefinition> TEXT_CATALOG = List.of(
            ConditionFieldDefinition.of("reason", "事由", ConditionFieldType.TEXT));

    private static String thresholdDesign(String firstValue, String secondValue) {
        return """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 %s 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"%s"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]},
                     {"id":"branch_2","name":"超过 %s 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"%s"}]}],
                      "nodes":[{"id":"node_3","type":"APPROVAL","name":"财务总监审批",
                                "approver":{"sourceType":"ROLE","targetId":827}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """.formatted(firstValue, firstValue, secondValue, secondValue);
    }

    @Test
    void lowerThresholdFirstMakesHigherThresholdBranchUnreachableAndBlocksPublish() {
        String design = thresholdDesign("5000", "10000");
        ProcessDesignDefinition.Definition definition =
                ProcessDesignDefinition.parseForSaveModel(design);

        List<ConditionReachability.Finding> findings =
                ConditionReachability.analyze(definition, AMOUNT_CATALOG);
        assertEquals(1, findings.size());
        assertEquals(ConditionReachability.LEVEL_BLOCKING, findings.get(0).level());
        assertEquals("cond_1", findings.get(0).nodeId());
        assertEquals("branch_2", findings.get(0).branchId());
        assertEquals("条件分支节点[金额分流]的分支[超过 10000 元加审]永远不可达："
                + "更高优先级分支[超过 5000 元加审]已覆盖其全部取值", findings.get(0).message());

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> ProcessDesignDefinition.requirePublishable(design, AMOUNT_CATALOG));
        assertEquals(findings.get(0).message(), failure.getMessage());
    }

    @Test
    void reorderedThresholdsKeepBothReachableAndWarnPartialOverlap() {
        String design = thresholdDesign("10000", "5000");
        ProcessDesignDefinition.Definition definition =
                ProcessDesignDefinition.parseForSaveModel(design);

        List<ConditionReachability.Finding> findings =
                ConditionReachability.analyze(definition, AMOUNT_CATALOG);
        assertEquals(1, findings.size());
        assertEquals(ConditionReachability.LEVEL_WARNING, findings.get(0).level());
        assertEquals("cond_1", findings.get(0).nodeId());
        assertEquals("branch_2", findings.get(0).branchId());
        assertEquals("条件分支节点[金额分流]的分支[超过 5000 元加审]"
                + "与更高优先级分支[超过 10000 元加审]存在部分重叠，重叠取值按更高优先级分支流转",
                findings.get(0).message());

        assertEquals(3, ProcessDesignDefinition.approvalNodes(
                ProcessDesignDefinition.requirePublishable(design, AMOUNT_CATALOG).nodes()).size());
    }

    @Test
    void contradictoryConditionsWithinBranchAreBlockingAndLocateBranch() {
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"矛盾区间",
                      "groups":[{"conditions":[
                        {"field":"amount","operator":"GT","value":"5000"},
                        {"field":"amount","operator":"LT","value":"4000"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        ProcessDesignDefinition.Definition definition =
                ProcessDesignDefinition.parseForSaveModel(design);
        List<ConditionReachability.Finding> findings =
                ConditionReachability.analyze(definition, AMOUNT_CATALOG);
        assertEquals(1, findings.size());
        assertEquals(ConditionReachability.LEVEL_BLOCKING, findings.get(0).level());
        assertEquals("branch_1", findings.get(0).branchId());
        assertTrue(findings.get(0).message().contains("相互矛盾"), findings.get(0).message());
        assertThrows(IllegalArgumentException.class,
                () -> ProcessDesignDefinition.requirePublishable(design, AMOUNT_CATALOG));
    }

    @Test
    void dateOptionAndOrgConditionsAreAnalyzedWithTypeSemantics() {
        List<ConditionFieldDefinition> catalog = List.of(
                ConditionFieldDefinition.of("needDate", "需要日期", ConditionFieldType.DATE),
                ConditionFieldDefinition.of("level", "级别", ConditionFieldType.OPTION),
                ConditionFieldDefinition.of("deptId", "部门", ConditionFieldType.DEPT));
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"综合分流",
                   "branches":[
                     {"id":"branch_1","name":"组织条件",
                      "groups":[{"conditions":[
                        {"field":"deptId","operator":"IN","value":"801,802"},
                        {"field":"level","operator":"ONE_OF","value":"normal,vip"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"复核",
                                "approver":{"sourceType":"DEPT_LEADER"}}]},
                     {"id":"branch_2","name":"非指定部门",
                      "groups":[{"conditions":[
                        {"field":"deptId","operator":"NOT_IN","value":"801,802"}]}],
                      "nodes":[{"id":"node_3","type":"APPROVAL","name":"二次复核",
                                "approver":{"sourceType":"DEPT_LEADER"}}]},
                     {"id":"branch_3","name":"日期矛盾",
                      "groups":[{"conditions":[
                        {"field":"needDate","operator":"AFTER","value":"2026-03-10"},
                        {"field":"needDate","operator":"BEFORE","value":"2026-03-01"}]}],
                      "nodes":[{"id":"node_4","type":"APPROVAL","name":"终审",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        ProcessDesignDefinition.Definition definition =
                ProcessDesignDefinition.parseForSaveModel(design);
        List<ConditionReachability.Finding> findings =
                ConditionReachability.analyze(definition, catalog);
        assertTrue(findings.stream().anyMatch(finding ->
                ConditionReachability.LEVEL_BLOCKING.equals(finding.level())
                        && "branch_3".equals(finding.branchId())
                        && finding.message().contains("相互矛盾")));
        assertFalse(findings.stream().anyMatch(finding -> "branch_1".equals(finding.branchId())));
        assertFalse(findings.stream().anyMatch(finding -> "branch_2".equals(finding.branchId())));
    }

    @Test
    void textContainsAfterEqualStaysReachableAndOnlyWarnsOverlap() {
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"文本分流",
                   "branches":[
                     {"id":"branch_1","name":"等于 foo",
                      "groups":[{"conditions":[{"field":"reason","operator":"EQ","value":"foo"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"甲",
                                "approver":{"sourceType":"DEPT_LEADER"}}]},
                     {"id":"branch_2","name":"包含 foo",
                      "groups":[{"conditions":[{"field":"reason","operator":"CONTAINS","value":"foo"}]}],
                      "nodes":[{"id":"node_3","type":"APPROVAL","name":"乙",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                     {"id":"node_4","type":"APPROVAL","name":"丙",
                      "approver":{"sourceType":"DEPT_LEADER"}}]}}
                ]}
                """;
        ProcessDesignDefinition.Definition definition =
                ProcessDesignDefinition.parseForSaveModel(design);
        List<ConditionReachability.Finding> findings =
                ConditionReachability.analyze(definition, TEXT_CATALOG);

        assertTrue(findings.stream().noneMatch(finding ->
                ConditionReachability.LEVEL_BLOCKING.equals(finding.level())
                        && "branch_2".equals(finding.branchId())), findings.toString());
        assertTrue(findings.stream().anyMatch(finding ->
                ConditionReachability.LEVEL_WARNING.equals(finding.level())
                        && "branch_2".equals(finding.branchId())), findings.toString());
        assertEquals(4, ProcessDesignDefinition.approvalNodes(
                ProcessDesignDefinition.requirePublishable(design, TEXT_CATALOG).nodes()).size());
    }

    @Test
    void nestedConditionNodeIsAnalyzedRecursively() {
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[
                        {"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                         "approver":{"sourceType":"ROLE","targetId":826}},
                        {"id":"cond_2","type":"CONDITION","name":"嵌套分流",
                         "branches":[
                           {"id":"inner_1","name":"超过 3000 元",
                            "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"3000"}]}],
                            "nodes":[{"id":"node_3","type":"APPROVAL","name":"嵌套复核",
                                      "approver":{"sourceType":"ROLE","targetId":827}}]},
                           {"id":"inner_2","name":"超过 6000 元",
                            "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"6000"}]}],
                            "nodes":[{"id":"node_4","type":"APPROVAL","name":"嵌套加审",
                                      "approver":{"sourceType":"ROLE","targetId":827}}]}
                         ],
                         "defaultBranch":{"id":"cond_2_default","name":"默认分支","nodes":[]}}
                      ]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        ProcessDesignDefinition.Definition definition =
                ProcessDesignDefinition.parseForSaveModel(design);
        List<ConditionReachability.Finding> findings =
                ConditionReachability.analyze(definition, AMOUNT_CATALOG);
        assertTrue(findings.stream().anyMatch(finding ->
                "cond_2".equals(finding.nodeId())
                        && "inner_2".equals(finding.branchId())
                        && ConditionReachability.LEVEL_BLOCKING.equals(finding.level())),
                findings.toString());
    }

    @Test
    void approvalFreePathBlocksAndLocatesBranchWhileCommonApprovalSatisfiesAllPaths() {
        String noApprovalOnDefault = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> ProcessDesignDefinition.requirePublishable(noApprovalOnDefault, AMOUNT_CATALOG));
        assertEquals("存在从发起到结束没有审批节点的路径：条件分支节点[金额分流]的分支[默认分支]",
                failure.getMessage());

        String commonApprovalBefore = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        assertEquals(2, ProcessDesignDefinition.approvalNodes(
                ProcessDesignDefinition.requirePublishable(commonApprovalBefore, AMOUNT_CATALOG).nodes())
                .size());
    }

    @Test
    void rejectsFreeWiringCyclesCrossBranchJumpsAndFourthLevelNesting() {
        assertEquals("流程设计不允许自由连线、循环或跨分支跳转", saveError("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批","approver":{"sourceType":"DEPT_LEADER"}}
                ],"edges":[{"from":"node_1","to":"node_1"}]}
                """));
        assertEquals("流程设计不允许自由连线、循环或跨分支跳转", saveError("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"},"next":"node_1"}
                ]}
                """));
        assertEquals("审批节点标识重复：node_2", saveError("""
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"分流",
                   "branches":[
                     {"id":"branch_1","name":"一","groups":[{"conditions":[{"field":"amount","operator":"GT","value":"1"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"甲","approver":{"sourceType":"DEPT_LEADER"}}]},
                     {"id":"branch_2","name":"二","groups":[{"conditions":[{"field":"amount","operator":"LT","value":"1"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"乙","approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """));
        assertEquals("条件分支最多嵌套三层", saveError(nestedConditionJson(4)));
        assertEquals("条件分支最多嵌套三层", publishError(nestedConditionJson(4)));
        assertEquals(1, ProcessDesignDefinition.parseForSaveModel(nestedConditionJson(3))
                .nodes().size());
    }

    @Test
    void hugeExponentThresholdIsSkippedConservativelyWithoutExpandingPlainText() {
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超大额",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"1e100000"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        ProcessDesignDefinition.Definition definition =
                ProcessDesignDefinition.parseForSaveModel(design);
        assertTrue(ConditionReachability.analyze(definition, AMOUNT_CATALOG).isEmpty());
    }

    @Test
    void orgIdThresholdsAreCanonicalizedLikeRuntime() {
        List<ConditionFieldDefinition> deptCatalog = List.of(
                ConditionFieldDefinition.of("deptId", "部门", ConditionFieldType.DEPT));
        String canonicalSame = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"部门分流",
                   "branches":[
                     {"id":"branch_1","name":"部门 1",
                      "groups":[{"conditions":[
                        {"field":"deptId","operator":"IN","value":"01"},
                        {"field":"deptId","operator":"IN","value":"1"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"复核",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        assertTrue(ConditionReachability.analyze(
                ProcessDesignDefinition.parseForSaveModel(canonicalSame), deptCatalog).isEmpty());
        assertEquals(2, ProcessDesignDefinition.approvalNodes(
                ProcessDesignDefinition.requirePublishable(canonicalSame, deptCatalog).nodes()).size());

        String contradictory = canonicalSame.replace(
                "\"operator\":\"IN\",\"value\":\"1\"",
                "\"operator\":\"IN\",\"value\":\"2\"");
        List<ConditionReachability.Finding> findings = ConditionReachability.analyze(
                ProcessDesignDefinition.parseForSaveModel(contradictory), deptCatalog);
        assertEquals(1, findings.size());
        assertEquals(ConditionReachability.LEVEL_BLOCKING, findings.get(0).level());
        assertEquals("branch_1", findings.get(0).branchId());
        assertTrue(findings.get(0).message().contains("相互矛盾"), findings.get(0).message());
    }

    @Test
    void optionJsonArrayThresholdsUseLosslessTokensInReachability() {
        List<ConditionFieldDefinition> catalog = List.of(
                ConditionFieldDefinition.of("level", "级别", ConditionFieldType.OPTION,
                        List.of(new ConditionFieldDefinition.Option("纽约", "New York"),
                                new ConditionFieldDefinition.Option("含逗号", "A,B"))));
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"选项分流",
                   "branches":[
                     {"id":"branch_1","name":"纽约",
                      "groups":[{"conditions":[
                        {"field":"level","operator":"ONE_OF","value":"[\\"New York\\"]"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"复核甲",
                                "approver":{"sourceType":"DEPT_LEADER"}}]},
                     {"id":"branch_2","name":"纽约重复",
                      "groups":[{"conditions":[
                        {"field":"level","operator":"EQ","value":"New York"}]}],
                      "nodes":[{"id":"node_3","type":"APPROVAL","name":"复核乙",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        List<ConditionReachability.Finding> findings = ConditionReachability.analyze(
                ProcessDesignDefinition.parseForSaveModel(design), catalog);
        assertEquals(1, findings.size(), findings.toString());
        assertEquals(ConditionReachability.LEVEL_BLOCKING, findings.get(0).level());
        assertEquals("branch_2", findings.get(0).branchId());
        assertTrue(findings.get(0).message().contains("已覆盖其全部取值"), findings.get(0).message());
    }

    private static String nestedConditionJson(int depth) {
        String child = "";
        for (int level = depth; level >= 1; level--) {
            String id = "cond_" + level;
            String nodeId = "node_" + level;
            child = """
                    {"id":"%s","type":"CONDITION","name":"第 %d 层分流",
                     "branches":[{"id":"branch_%d","name":"层分支","groups":[{"conditions":[
                       {"field":"amount","operator":"GT","value":"%d"}]}],
                       "nodes":[%s]}],
                     "defaultBranch":{"id":"%s_default","name":"默认分支","nodes":[]}}
                    """.formatted(id, level, level, level * 1000,
                    level == depth
                            ? "{\"id\":\"%s\",\"type\":\"APPROVAL\",\"name\":\"审批\",\"approver\":{\"sourceType\":\"DEPT_LEADER\"}}"
                                    .formatted(nodeId)
                            : child,
                    id);
        }
        return "{\"version\":1,\"nodes\":[" + child + "]}";
    }

    private static String saveError(String json) {
        return assertThrows(IllegalArgumentException.class,
                () -> ProcessDesignDefinition.parseForSaveModel(json)).getMessage();
    }

    private static String publishError(String json) {
        return assertThrows(IllegalArgumentException.class,
                () -> ProcessDesignDefinition.requirePublishable(json, AMOUNT_CATALOG)).getMessage();
    }
}
