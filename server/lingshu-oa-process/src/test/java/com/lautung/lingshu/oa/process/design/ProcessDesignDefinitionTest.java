package com.lautung.lingshu.oa.process.design;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 可视化设计定义的保存/发布结构校验（#572）。 */
class ProcessDesignDefinitionTest {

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

    private static String saveError(String json) {
        return assertThrows(IllegalArgumentException.class,
                () -> ProcessDesignDefinition.parseForSave(json)).getMessage();
    }

    private static String publishError(String json) {
        return assertThrows(IllegalArgumentException.class,
                () -> ProcessDesignDefinition.requirePublishable(json)).getMessage();
    }
}
