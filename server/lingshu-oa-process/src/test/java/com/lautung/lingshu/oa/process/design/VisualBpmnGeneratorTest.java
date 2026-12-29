package com.lautung.lingshu.oa.process.design;

import com.lautung.lingshu.oa.process.publication.BpmnUserTasks;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 设计定义生成确定性 BPMN/zip 的纯函数合同（#572）。 */
class VisualBpmnGeneratorTest {

    private static final List<ProcessDesignDefinition.Node> NODES = List.of(
            new ProcessDesignDefinition.Node("node_1", "部门&<主管>", 
                    new ProcessDesignDefinition.Approver("DEPT_LEADER", null), 0, 0),
            new ProcessDesignDefinition.Node("node_2", "财务审批",
                    new ProcessDesignDefinition.Approver("ROLE", 7L), 0, 1));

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
}
