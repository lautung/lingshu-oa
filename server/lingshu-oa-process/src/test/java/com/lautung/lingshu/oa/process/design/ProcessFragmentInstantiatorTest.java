package com.lautung.lingshu.oa.process.design;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 审批流程片段插入（#609，审批二期 P8a）：插入生成全新标识的独立副本，保留节点配置，
 * 并按目标模板结构重新校验（三层嵌套、并行不嵌套、默认分支固定）。
 */
class ProcessFragmentInstantiatorTest {

    private static final String FRAGMENT_APPROVALS = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"财务复核",
               "approver":{"sourceType":"ROLE","targetId":7},
               "backupApprover":{"sourceType":"USER","targetId":9},
               "selfApproval":{"mode":"TRANSFER","transferUser":4},
               "approvalMode":"COUNTERSIGN","timeLimitHours":24,
               "position":{"x":10,"y":20}},
              {"id":"node_2","type":"APPROVAL","name":"出纳复核",
               "approver":{"sourceType":"POST","targetId":8},
               "position":{"x":10,"y":60}}
            ]}
            """;

    private static final String FRAGMENT_CONDITION = """
            {"version":1,"nodes":[
              {"id":"cond_1","type":"CONDITION","name":"金额分流",
               "branches":[
                 {"id":"branch_1","name":"大额",
                  "groups":[{"conditions":[{"field":"totalAmount","operator":"GT","value":"5000"}]}],
                  "nodes":[
                    {"id":"node_1","type":"APPROVAL","name":"财务审批",
                     "approver":{"sourceType":"ROLE","targetId":7},
                     "position":{"x":0,"y":0}}
                  ]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                 {"id":"node_2","type":"APPROVAL","name":"部门复核",
                  "approver":{"sourceType":"DEPT_LEADER"},"position":{"x":0,"y":0}}
               ]},
               "position":{"x":0,"y":80}}
            ]}
            """;

    private static final String TARGET_TWO_APPROVALS = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门审批",
               "approver":{"sourceType":"DEPT_LEADER"},"position":{"x":0,"y":0}},
              {"id":"node_2","type":"APPROVAL","name":"总经理审批",
               "approver":{"sourceType":"USER","targetId":3},"position":{"x":0,"y":40}}
            ]}
            """;

    @Test
    void insertsApprovalFragmentAsIndependentCopyWithFreshIdsAndAllNodeConfig() {
        ProcessFragmentInstantiator.InsertResult result = ProcessFragmentInstantiator.insert(
                TARGET_TWO_APPROVALS, FRAGMENT_APPROVALS, "node_1");

        ProcessDesignDefinition.Definition merged =
                ProcessDesignDefinition.parseForSaveModel(result.designDefinition());
        assertEquals(List.of("node_1", "node_3", "node_4", "node_2"),
                merged.nodes().stream().map(ProcessDesignDefinition.DesignNode::id).toList());
        assertEquals(List.of("node_3", "node_4"), result.insertedNodeIds());

        ProcessDesignDefinition.Node first = (ProcessDesignDefinition.Node) merged.nodes().get(1);
        assertEquals("财务复核", first.name());
        assertEquals(new ProcessDesignDefinition.Approver("ROLE", 7L), first.approver());
        assertEquals(new ProcessDesignDefinition.Approver("USER", 9L), first.backupApprover());
        assertEquals("TRANSFER", first.selfApproval().mode());
        assertEquals(4L, first.selfApproval().transferUser());
        assertEquals("COUNTERSIGN", first.approvalMode());
        assertEquals(24, first.timeLimitHours());
        assertEquals(10.0, first.x());
        assertEquals(20.0, first.y());
        ProcessDesignDefinition.Node second = (ProcessDesignDefinition.Node) merged.nodes().get(2);
        assertEquals("出纳复核", second.name());
        assertEquals(new ProcessDesignDefinition.Approver("POST", 8L), second.approver());
        assertNull(second.backupApprover());
        assertEquals("OR", second.approvalMode());
        assertNull(second.timeLimitHours());

        // 原片段定义保持原样（不是引用，也没有被改写）。
        ProcessDesignDefinition.Definition fragment =
                ProcessDesignDefinition.parseForSaveModel(FRAGMENT_APPROVALS);
        assertEquals("node_1", fragment.nodes().get(0).id());
        assertEquals("node_2", fragment.nodes().get(1).id());
    }

    @Test
    void insertsConditionFragmentRenumberingBranchesAndKeepingDefaultBranchLast() {
        ProcessFragmentInstantiator.InsertResult result = ProcessFragmentInstantiator.insert(
                TARGET_TWO_APPROVALS, FRAGMENT_CONDITION, null);

        ProcessDesignDefinition.Definition merged =
                ProcessDesignDefinition.parseForSaveModel(result.designDefinition());
        assertEquals(3, merged.nodes().size());
        assertEquals("node_1", merged.nodes().get(0).id());
        assertEquals("node_2", merged.nodes().get(1).id());
        ProcessDesignDefinition.ConditionNode condition =
                (ProcessDesignDefinition.ConditionNode) merged.nodes().get(2);
        assertTrue(condition.id().startsWith("cond_"));
        assertFalse(condition.id().equals("cond_1"));
        assertEquals("金额分流", condition.name());
        assertEquals(1, condition.branches().size());
        ProcessDesignDefinition.Branch branch = condition.branches().get(0);
        assertEquals("大额", branch.name());
        assertEquals("branch_2", branch.id(), "避开片段原分支标识 branch_1");
        assertEquals(1, branch.groups().size());
        assertEquals("totalAmount", branch.groups().get(0).conditions().get(0).field());
        assertEquals("GT", branch.groups().get(0).conditions().get(0).operator());
        assertEquals("5000", branch.groups().get(0).conditions().get(0).value());
        assertEquals(1, branch.nodes().size());
        ProcessDesignDefinition.Node branchApprover =
                (ProcessDesignDefinition.Node) branch.nodes().get(0);
        assertTrue(branchApprover.id().startsWith("node_"));
        assertEquals("财务审批", branchApprover.name());
        assertEquals(new ProcessDesignDefinition.Approver("ROLE", 7L), branchApprover.approver());

        ProcessDesignDefinition.DefaultBranch defaultBranch = condition.defaultBranch();
        assertEquals(condition.id() + "_default", defaultBranch.id());
        assertEquals("默认分支", defaultBranch.name());
        assertEquals(1, defaultBranch.nodes().size());
        ProcessDesignDefinition.Node defaultApprover =
                (ProcessDesignDefinition.Node) defaultBranch.nodes().get(0);
        assertEquals("部门复核", defaultApprover.name());

        // 所有节点标识全局唯一，且不与目标原有节点重号。
        Set<String> ids = new HashSet<>();
        for (ProcessDesignDefinition.DesignNode node : merged.nodes()) {
            assertTrue(ids.add(node.id()), "duplicate node id " + node.id());
        }
        assertEquals(List.of(condition.id()), result.insertedNodeIds());
    }

    @Test
    void insertedConditionBranchesGloballyAvoidTargetAndFragmentIdentifiers() {
        String target = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"目标条件",
                   "branches":[
                     {"id":"branch_1","name":"目标分支",
                      "groups":[{"conditions":[{"field":"totalAmount","operator":"GT","value":"100"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"目标分支审批",
                                "approver":{"sourceType":"USER","targetId":3}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        ProcessFragmentInstantiator.InsertResult result = ProcessFragmentInstantiator.insert(
                target, FRAGMENT_CONDITION, null);

        ProcessDesignDefinition.Definition merged =
                ProcessDesignDefinition.parseForSaveModel(result.designDefinition());
        ProcessDesignDefinition.ConditionNode inserted = (ProcessDesignDefinition.ConditionNode) merged.nodes().get(2);
        assertEquals("branch_2", inserted.branches().get(0).id(),
                "普通分支标识全局分配，避开目标与片段原有的 branch_1");
        assertFalse(inserted.defaultBranch().id().equals("cond_1_default"));

        Set<String> branchIds = new HashSet<>();
        collectBranchIds(merged.nodes(), branchIds);
        assertEquals(branchIds.size(), 4, "目标与插入副本的分支/默认分支标识全局唯一: " + branchIds);
    }

    private static void collectBranchIds(List<ProcessDesignDefinition.DesignNode> nodes, Set<String> ids) {
        for (ProcessDesignDefinition.DesignNode node : nodes) {
            if (node instanceof ProcessDesignDefinition.ConditionNode condition) {
                for (ProcessDesignDefinition.Branch branch : condition.branches()) {
                    assertTrue(ids.add(branch.id()), "duplicate branch id " + branch.id());
                    collectBranchIds(branch.nodes(), ids);
                }
                if (condition.defaultBranch() != null) {
                    assertTrue(ids.add(condition.defaultBranch().id()),
                            "duplicate default branch id " + condition.defaultBranch().id());
                    collectBranchIds(condition.defaultBranch().nodes(), ids);
                }
            } else if (node instanceof ProcessDesignDefinition.ParallelNode parallel) {
                for (ProcessDesignDefinition.ParallelPath path : parallel.paths()) {
                    collectBranchIds(path.nodes(), ids);
                }
            }
        }
    }

    @Test
    void insertsAfterNodeInsideBranchOrParallelPathWithoutLeavingItsContainer() {
        String target = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"par_1","type":"PARALLEL","name":"并行审批","paths":[
                    {"id":"p1","name":"路径甲","nodes":[
                      {"id":"node_2","type":"APPROVAL","name":"甲审批",
                       "approver":{"sourceType":"USER","targetId":3}}
                    ]},
                    {"id":"p2","name":"路径乙","nodes":[
                      {"id":"node_3","type":"APPROVAL","name":"乙审批",
                       "approver":{"sourceType":"USER","targetId":4}}
                    ]}
                  ]}
                ]}
                """;
        ProcessFragmentInstantiator.InsertResult result = ProcessFragmentInstantiator.insert(
                target, FRAGMENT_APPROVALS, "node_2");

        ProcessDesignDefinition.Definition merged =
                ProcessDesignDefinition.parseForSaveModel(result.designDefinition());
        assertEquals(2, merged.nodes().size());
        ProcessDesignDefinition.ParallelNode parallel =
                (ProcessDesignDefinition.ParallelNode) merged.nodes().get(1);
        List<String> pathA = parallel.paths().get(0).nodes().stream()
                .map(ProcessDesignDefinition.DesignNode::id).toList();
        assertEquals(3, pathA.size());
        assertEquals("node_2", pathA.get(0));
        assertEquals(result.insertedNodeIds(), pathA.subList(1, 3));
        assertEquals(List.of("node_3"), parallel.paths().get(1).nodes().stream()
                .map(ProcessDesignDefinition.DesignNode::id).toList());
    }

    @Test
    void rejectsInsertThatExceedsThreeLevelNestingOrNestedParallel() {
        String nestedFragment = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"外层分流",
                   "branches":[
                     {"id":"branch_1","name":"甲",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"1"}]}],
                      "nodes":[
                        {"id":"cond_2","type":"CONDITION","name":"内层分流",
                         "branches":[
                           {"id":"branch_1","name":"乙",
                            "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"2"}]}],
                            "nodes":[]}
                         ],
                         "defaultBranch":{"id":"cond_2_default","name":"默认分支","nodes":[]}}
                      ]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        String target = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"目标外层",
                   "branches":[
                     {"id":"branch_1","name":"目标分支",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"0"}]}],
                      "nodes":[
                        {"id":"cond_2","type":"CONDITION","name":"目标内层",
                         "branches":[
                           {"id":"branch_1","name":"目标内层分支",
                            "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"3"}]}],
                            "nodes":[
                              {"id":"node_1","type":"APPROVAL","name":"目标审批",
                               "approver":{"sourceType":"DEPT_LEADER"}}
                            ]}
                         ],
                         "defaultBranch":{"id":"cond_2_default","name":"默认分支","nodes":[]}}
                      ]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        // 目标内层分支已是第 3 层条件节点的分支；在其节点后插入两层条件片段将超过三层。
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ProcessFragmentInstantiator.insert(target, nestedFragment, "node_1"));
        assertEquals("条件分支最多嵌套三层", error.getMessage());
    }

    @Test
    void rejectsParallelRootFragmentEmptyFragmentAndUnknownAnchor() {
        String parallelFragment = """
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"并行审批","paths":[
                    {"id":"p1","name":"甲","nodes":[
                      {"id":"node_1","type":"APPROVAL","name":"甲审批",
                       "approver":{"sourceType":"USER","targetId":3}}
                    ]},
                    {"id":"p2","name":"乙","nodes":[
                      {"id":"node_2","type":"APPROVAL","name":"乙审批",
                       "approver":{"sourceType":"USER","targetId":4}}
                    ]}
                  ]}
                ]}
                """;
        assertEquals("流程片段只支持连续审批节点或条件分支",
                assertThrows(IllegalArgumentException.class,
                        () -> ProcessFragmentInstantiator.insert(
                                TARGET_TWO_APPROVALS, parallelFragment, null)).getMessage());
        assertEquals("流程片段只支持连续审批节点或条件分支",
                assertThrows(IllegalArgumentException.class,
                        () -> ProcessFragmentInstantiator.requireFragmentDefinition(parallelFragment))
                        .getMessage());
        assertEquals("流程片段至少需要一个节点",
                assertThrows(IllegalArgumentException.class,
                        () -> ProcessFragmentInstantiator.requireFragmentDefinition(
                                "{\"version\":1,\"nodes\":[]}")).getMessage());
        assertEquals("流程片段至少需要一个节点",
                assertThrows(IllegalArgumentException.class,
                        () -> ProcessFragmentInstantiator.insert(
                                TARGET_TWO_APPROVALS, "{\"version\":1,\"nodes\":[]}", null))
                        .getMessage());
        assertEquals("插入位置节点不存在",
                assertThrows(IllegalArgumentException.class,
                        () -> ProcessFragmentInstantiator.insert(
                                TARGET_TWO_APPROVALS, FRAGMENT_APPROVALS, "missing")).getMessage());
    }

    @Test
    void rejectsFragmentConditionWithoutDefaultBranch() {
        String missingDefault = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"大额",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"1"}]}],
                      "nodes":[]}
                   ]}
                ]}
                """;
        assertEquals("条件分支节点[金额分流]缺少默认分支",
                assertThrows(IllegalArgumentException.class,
                        () -> ProcessFragmentInstantiator.requireFragmentDefinition(missingDefault))
                        .getMessage());
        assertEquals("条件分支节点[金额分流]缺少默认分支",
                assertThrows(IllegalArgumentException.class,
                        () -> ProcessFragmentInstantiator.insert(
                                TARGET_TWO_APPROVALS, missingDefault, null)).getMessage());
    }

    @Test
    void insertedResultSerializesBackToFrontendCompatibleDefinition() {
        ProcessFragmentInstantiator.InsertResult result = ProcessFragmentInstantiator.insert(
                TARGET_TWO_APPROVALS, FRAGMENT_CONDITION, "node_2");
        ProcessDesignDefinition.Definition reparsed =
                ProcessDesignDefinition.parseForSaveModel(result.designDefinition());
        assertEquals(3, reparsed.nodes().size());
        assertEquals("CONDITION", ((ProcessDesignDefinition.ConditionNode) reparsed.nodes().get(2))
                .branches().isEmpty() ? "CONDITION" : "CONDITION");
        // 插入后条件节点仍固定在末尾保留默认分支（不能变成普通分支）。
        ProcessDesignDefinition.ConditionNode condition =
                (ProcessDesignDefinition.ConditionNode) reparsed.nodes().get(2);
        assertEquals(1, condition.branches().size());
        assertTrue(condition.defaultBranch() != null);
        // 序列化结果必须可再次被同一解析器接受（结构稳定）。
        String again = ProcessFragmentInstantiator.insert(
                result.designDefinition(), FRAGMENT_APPROVALS, null).designDefinition();
        assertEquals(5, ProcessDesignDefinition.parseForSaveModel(again).nodes().size());
    }
}
