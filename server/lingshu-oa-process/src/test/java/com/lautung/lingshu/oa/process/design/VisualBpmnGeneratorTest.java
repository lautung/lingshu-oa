package com.lautung.lingshu.oa.process.design;

import com.lautung.lingshu.oa.process.publication.BpmnUserTasks;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 设计定义生成确定性 BPMN/zip 的纯函数合同（#572）。 */
class VisualBpmnGeneratorTest {

    private static final List<ProcessDesignDefinition.Node> NODES = List.of(
            ProcessDesignDefinition.Node.builder("node_1", "部门&<主管>",
                    new ProcessDesignDefinition.Approver("DEPT_LEADER", null), 0, 0).build(),
            ProcessDesignDefinition.Node.builder("node_2", "财务审批",
                    new ProcessDesignDefinition.Approver("ROLE", 7L), 0, 1).build());
    private static final ProcessDesignDefinition.Definition CONDITION_DESIGN =
            ProcessDesignDefinition.parseForSaveModel("""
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
                    """);

    @Test
    void generatesExclusiveGatewayWithControlledConditionExpressionAndDeterministicBytes() throws IOException {
        String xml = VisualBpmnGenerator.toBpmnXml("visual_9_v1", CONDITION_DESIGN);

        assertTrue(xml.contains("<exclusiveGateway id=\"__split_cond_1\" default=\"__flow_4\"/>"), xml);
        assertTrue(xml.contains("<exclusiveGateway id=\"__merge_cond_1\"/>"));
        assertTrue(xml.contains(
                "${conditionRoute.isSelected(execution, 'cond_1', 'branch_1')}"));
        assertTrue(xml.contains("<userTask id=\"node_1\" name=\"部门负责人审批\"/>"));
        assertTrue(xml.contains("<userTask id=\"node_2\" name=\"财务审批\"/>"));
        assertTrue(xml.contains("sourceRef=\"__split_cond_1\" targetRef=\"node_2\""));
        assertTrue(xml.contains("sourceRef=\"__split_cond_1\" targetRef=\"__merge_cond_1\"/>"));
        assertTrue(xml.contains("sourceRef=\"__merge_cond_1\" targetRef=\"__end\""));

        byte[] first = VisualBpmnGenerator.toZipBytes("visual_9_v1", CONDITION_DESIGN);
        byte[] second = VisualBpmnGenerator.toZipBytes("visual_9_v1", CONDITION_DESIGN);
        assertArrayEquals(first, second, "含条件分支也必须确定性生成同一份 zip");

        List<BpmnUserTasks.UserTaskRef> tasks = BpmnUserTasks.parse(first, "visual_9_v1");
        assertEquals(2, tasks.size());
        assertEquals("node_1", tasks.get(0).key());
        assertEquals("node_2", tasks.get(1).key());
    }

    @Test
    void generatesSequentialBpmnWithEscapedNamesAndStableZipBytes() throws IOException {
        String xml = VisualBpmnGenerator.toBpmnXml("visual_9_v1", NODES);

        assertTrue(xml.contains("<process id=\"visual_9_v1\" isExecutable=\"true\">"));
        assertTrue(xml.contains("<userTask id=\"node_1\" name=\"部门&amp;&lt;主管&gt;\"/>"));
        assertTrue(xml.contains("sourceRef=\"__start\" targetRef=\"node_1\""));
        assertTrue(xml.contains("sourceRef=\"node_1\" targetRef=\"node_2\""));
        assertTrue(xml.contains("sourceRef=\"node_2\" targetRef=\"__end\""));

        byte[] first = VisualBpmnGenerator.toZipBytes("visual_9_v1", NODES);
        byte[] second = VisualBpmnGenerator.toZipBytes("visual_9_v1", NODES);
        assertArrayEquals(first, second, "同输入必须确定性生成同一份 zip");

        List<BpmnUserTasks.UserTaskRef> tasks = BpmnUserTasks.parse(first, "visual_9_v1");
        assertEquals(2, tasks.size());
        assertEquals("node_1", tasks.get(0).key());
        assertEquals("部门&<主管>", tasks.get(0).name());
        assertEquals("node_2", tasks.get(1).key());
    }

    @Test
    void generatesNestedGatewaysWithLayerByLayerMergeAndFixedDefaultAtEnd() throws IOException {
        ProcessDesignDefinition.Definition definition = ProcessDesignDefinition.parseForSaveModel("""
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"第一层",
                   "branches":[
                     {"id":"branch_1","name":"第一层分支",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"1000"}]}],
                      "nodes":[
                        {"id":"cond_2","type":"CONDITION","name":"第二层",
                         "branches":[
                           {"id":"branch_2","name":"第二层分支",
                            "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                            "nodes":[
                              {"id":"cond_3","type":"CONDITION","name":"第三层",
                               "branches":[
                                 {"id":"branch_3","name":"第三层分支",
                                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"10000"}]}],
                                  "nodes":[{"id":"node_1","type":"APPROVAL","name":"深度审批",
                                            "approver":{"sourceType":"DEPT_LEADER"}}]}
                               ],
                               "defaultBranch":{"id":"cond_3_default","name":"默认分支","nodes":[]}}
                            ]}
                         ],
                         "defaultBranch":{"id":"cond_2_default","name":"默认分支","nodes":[]}}
                      ]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """);

        String xml = VisualBpmnGenerator.toBpmnXml("visual_nested_v1", definition);

        assertEquals(6, countOf(xml, "<exclusiveGateway "), xml);
        assertTrue(xml.contains("<exclusiveGateway id=\"__split_cond_1\" default=\"__flow_9\"/>"));
        assertTrue(xml.contains("<exclusiveGateway id=\"__split_cond_2\" default=\"__flow_7\"/>"));
        assertTrue(xml.contains("<exclusiveGateway id=\"__split_cond_3\" default=\"__flow_5\"/>"));
        assertTrue(xml.contains("${conditionRoute.isSelected(execution, 'cond_1', 'branch_1')}"));
        assertTrue(xml.contains("${conditionRoute.isSelected(execution, 'cond_2', 'branch_2')}"));
        assertTrue(xml.contains("${conditionRoute.isSelected(execution, 'cond_3', 'branch_3')}"));
        assertTrue(xml.contains("sourceRef=\"__merge_cond_3\" targetRef=\"__merge_cond_2\""));
        assertTrue(xml.contains("sourceRef=\"__merge_cond_2\" targetRef=\"__merge_cond_1\""));
        assertTrue(xml.contains("sourceRef=\"__merge_cond_1\" targetRef=\"__end\""));
    }

    @Test
    void generatesUserTasksInDesignOrderForReorderedAndCopiedIds() throws IOException {
        ProcessDesignDefinition.Definition definition = ProcessDesignDefinition.parseForSaveModel("""
                {"version":1,"nodes":[
                  {"id":"node_3","type":"APPROVAL","name":"C",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"node_1","type":"APPROVAL","name":"A",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"node_4","type":"APPROVAL","name":"A 副本",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"分流",
                   "branches":[
                     {"id":"branch_1","name":"一",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"1"}]}],
                      "nodes":[
                        {"id":"node_5","type":"APPROVAL","name":"分支后审",
                         "approver":{"sourceType":"DEPT_LEADER"}},
                        {"id":"node_2","type":"APPROVAL","name":"分支先审",
                         "approver":{"sourceType":"DEPT_LEADER"}}
                      ]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """);

        String xml = VisualBpmnGenerator.toBpmnXml("visual_order_v1", definition);

        assertTrue(xml.contains("sourceRef=\"__start\" targetRef=\"node_3\""), xml);
        assertTrue(xml.contains("sourceRef=\"node_3\" targetRef=\"node_1\""));
        assertTrue(xml.contains("sourceRef=\"node_1\" targetRef=\"node_4\""));
        assertTrue(xml.contains("sourceRef=\"node_4\" targetRef=\"__split_cond_1\""));
        assertTrue(xml.contains("sourceRef=\"__split_cond_1\" targetRef=\"node_5\""));
        assertTrue(xml.contains("sourceRef=\"node_5\" targetRef=\"node_2\""));
        assertTrue(xml.contains("sourceRef=\"node_2\" targetRef=\"__merge_cond_1\""));
        assertTrue(xml.contains("sourceRef=\"__merge_cond_1\" targetRef=\"__end\""));

        List<BpmnUserTasks.UserTaskRef> tasks =
                BpmnUserTasks.parse(VisualBpmnGenerator.toZipBytes("visual_order_v1", definition),
                        "visual_order_v1");
        assertEquals(
                List.of("node_3", "node_1", "node_4", "node_5", "node_2"),
                tasks.stream().map(BpmnUserTasks.UserTaskRef::key).toList());
    }

    @Test
    void generatesCountersignMultiInstanceWithFrozenRosterExpression() throws IOException {
        ProcessDesignDefinition.Definition definition = ProcessDesignDefinition.parseForSaveModel("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"全员会签",
                   "approver":{"sourceType":"ROLE","targetId":821},
                   "approvalMode":"COUNTERSIGN"},
                  {"id":"node_2","type":"APPROVAL","name":"后续或签",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """);

        String xml = VisualBpmnGenerator.toBpmnXml("visual_cs_v1", definition);

        assertTrue(xml.contains("xmlns:flowable=\"http://flowable.org/bpmn\""), xml);
        assertTrue(xml.contains(
                "<userTask id=\"node_1\" name=\"全员会签\" flowable:assignee=\"${countersignApprover}\">"), xml);
        assertTrue(xml.contains(
                "<multiInstanceLoopCharacteristics isSequential=\"false\" "
                        + "flowable:collection=\"${countersignRoster.resolve(execution, 'node_1')}\" "
                        + "flowable:elementVariable=\"countersignApprover\"/>"), xml);
        assertTrue(xml.contains("<userTask id=\"node_2\" name=\"后续或签\"/>"), xml);
        assertTrue(xml.contains("sourceRef=\"node_1\" targetRef=\"node_2\""), xml);

        byte[] first = VisualBpmnGenerator.toZipBytes("visual_cs_v1", definition);
        byte[] second = VisualBpmnGenerator.toZipBytes("visual_cs_v1", definition);
        assertArrayEquals(first, second, "含会签节点也必须确定性生成同一份 zip");

        List<BpmnUserTasks.UserTaskRef> tasks = BpmnUserTasks.parse(first, "visual_cs_v1");
        assertEquals(2, tasks.size());
        assertEquals("node_1", tasks.get(0).key());
        assertEquals("node_2", tasks.get(1).key());
    }

    @Test
    void generatesParallelForkJoinWithPathsAndCountersignInsidePath() throws IOException {
        ProcessDesignDefinition.Definition definition = ProcessDesignDefinition.parseForSaveModel("""
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行",
                   "paths":[
                     {"id":"path_1","name":"财务路径","nodes":[
                       {"id":"node_1","type":"APPROVAL","name":"财务审批",
                        "approver":{"sourceType":"DEPT_LEADER"}},
                       {"id":"node_2","type":"APPROVAL","name":"财务会签",
                        "approver":{"sourceType":"ROLE","targetId":821},
                        "approvalMode":"COUNTERSIGN"}]},
                     {"id":"path_2","name":"行政路径","nodes":[
                       {"id":"cond_1","type":"CONDITION","name":"行政分流",
                        "branches":[
                          {"id":"branch_1","name":"大额",
                           "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                           "nodes":[{"id":"node_3","type":"APPROVAL","name":"行政审批",
                                     "approver":{"sourceType":"DEPT_LEADER"}}]}
                        ],
                        "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}]}
                   ]},
                  {"id":"node_4","type":"APPROVAL","name":"汇合后公共审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """);

        String xml = VisualBpmnGenerator.toBpmnXml("visual_parallel_v1", definition);

        assertTrue(xml.contains("xmlns:flowable=\"http://flowable.org/bpmn\""), xml);
        assertTrue(xml.contains("<parallelGateway id=\"__split_par_1\"/>"), xml);
        assertTrue(xml.contains("<parallelGateway id=\"__merge_par_1\"/>"), xml);
        assertTrue(xml.contains("sourceRef=\"__start\" targetRef=\"__split_par_1\""), xml);
        assertTrue(xml.contains("sourceRef=\"__split_par_1\" targetRef=\"node_1\""), xml);
        assertTrue(xml.contains("sourceRef=\"__split_par_1\" targetRef=\"__split_cond_1\""), xml);
        assertTrue(xml.contains("sourceRef=\"node_2\" targetRef=\"__merge_par_1\""), xml);
        assertTrue(xml.contains("sourceRef=\"__merge_cond_1\" targetRef=\"__merge_par_1\""), xml);
        assertTrue(xml.contains("sourceRef=\"__merge_par_1\" targetRef=\"node_4\""), xml);
        assertTrue(xml.contains("sourceRef=\"node_4\" targetRef=\"__end\""), xml);
        assertTrue(xml.contains("countersignRoster.resolve(execution, 'node_2')"), xml);
        assertEquals(2, countOf(xml, "<parallelGateway "), "fork + join 两个并行网关");

        byte[] first = VisualBpmnGenerator.toZipBytes("visual_parallel_v1", definition);
        byte[] second = VisualBpmnGenerator.toZipBytes("visual_parallel_v1", definition);
        assertArrayEquals(first, second, "含并行路径也必须确定性生成同一份 zip");

        List<BpmnUserTasks.UserTaskRef> tasks = BpmnUserTasks.parse(first, "visual_parallel_v1");
        assertEquals(List.of("node_1", "node_2", "node_3", "node_4"),
                tasks.stream().map(BpmnUserTasks.UserTaskRef::key).toList());
    }

    @Test
    void orSignNodesKeepPlainUserTaskAndLegacyXmlShape() {
        String xml = VisualBpmnGenerator.toBpmnXml("visual_or_v1", NODES);

        assertFalse(xml.contains("multiInstanceLoopCharacteristics"), xml);
        assertFalse(xml.contains("xmlns:flowable"), "或签流程不引入 Flowable 扩展命名空间");
        assertTrue(xml.contains("<userTask id=\"node_1\" name=\"部门&amp;&lt;主管&gt;\"/>"), xml);
    }

    private static int countOf(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
