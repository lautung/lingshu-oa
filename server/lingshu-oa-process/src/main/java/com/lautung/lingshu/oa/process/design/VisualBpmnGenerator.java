package com.lautung.lingshu.oa.process.design;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 可视化设计定义 → 顺序审批 BPMN 生成器（ADR 0091/0094）。
 *
 * <p>生成产物完全确定：同一份设计定义与流程定义 key 永远得到同一份 BPMN 与 zip 字节，
 * 便于内容寻址存储与发布证据核验。生成的 userTask id 就是设计节点 id，名称只作展示；
 * 审批人不由 BPMN assignee 写死，而是发布时由设计定义派生冻结 sidecar（复用 ADR 0069）。
 */
public final class VisualBpmnGenerator {

    /** 固定条目时间，保证同一输入得到同一内容摘要（与 ApproverSidecar 同一口径）。 */
    private static final long FIXED_ENTRY_TIME = java.sql.Timestamp.valueOf("2026-01-01 00:00:00").getTime();

    private VisualBpmnGenerator() {
    }

    public static String bpmnEntryName(String processDefinitionKey) {
        return processDefinitionKey + ".bpmn20.xml";
    }

    public static String toBpmnXml(String processDefinitionKey, List<ProcessDesignDefinition.Node> nodes) {
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\"\n");
        xml.append("             xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n");
        xml.append("             targetNamespace=\"http://bpmn.io/schema/bpmn\">\n");
        xml.append("  <process id=\"").append(escape(processDefinitionKey))
                .append("\" isExecutable=\"true\">\n");
        xml.append("    <startEvent id=\"__start\"/>\n");
        for (ProcessDesignDefinition.Node node : nodes) {
            xml.append("    <userTask id=\"").append(escape(node.id()))
                    .append("\" name=\"").append(escape(node.name())).append("\"/>\n");
        }
        xml.append("    <endEvent id=\"__end\"/>\n");
        String previous = "__start";
        for (int index = 0; index < nodes.size(); index++) {
            String target = nodes.get(index).id();
            xml.append("    <sequenceFlow id=\"__flow_").append(index).append("\" sourceRef=\"")
                    .append(escape(previous)).append("\" targetRef=\"").append(escape(target))
                    .append("\"/>\n");
            previous = target;
        }
        xml.append("    <sequenceFlow id=\"__flow_").append(nodes.size())
                .append("\" sourceRef=\"").append(escape(previous))
                .append("\" targetRef=\"__end\"/>\n");
        xml.append("  </process>\n");
        xml.append("</definitions>\n");
        return xml.toString();
    }

    public static byte[] toZipBytes(String processDefinitionKey, List<ProcessDesignDefinition.Node> nodes)
            throws IOException {
        String xml = toBpmnXml(processDefinitionKey, nodes);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            ZipEntry entry = new ZipEntry(bpmnEntryName(processDefinitionKey));
            entry.setTime(FIXED_ENTRY_TIME);
            zip.putNextEntry(entry);
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
