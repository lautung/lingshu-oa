package com.lautung.lingshu.oa.process.design;

import com.lautung.lingshu.oa.process.approval.ApprovalMode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 可视化设计定义 → BPMN 生成器（ADR 0091/0094）。
 *
 * <p>生成产物完全确定：同一份设计定义与流程定义 key 永远得到同一份 BPMN 与 zip 字节，
 * 便于内容寻址存储与发布证据核验。生成的 userTask id 就是设计节点 id，名称只作展示；
 * 审批人不由 BPMN assignee 写死，而是发布时由设计定义派生冻结 sidecar（复用 ADR 0069）。
 *
 * <p>条件分支节点生成排他网关 + 各分支路径 + 自动汇合网关（#576）：分支按设计顺序在 XML
 * 中出现，条件序列流只调用受控的 {@code conditionRoute} 组件并传入通过校验的节点/分支标识，
 * 不把管理员输入的字段或阈值拼进引擎表达式；默认分支作为网关 default 流。
 */
public final class VisualBpmnGenerator {

    /** 固定条目时间，保证同一输入得到同一内容摘要（与 ApproverSidecar 同一口径）。 */
    private static final long FIXED_ENTRY_TIME = java.sql.Timestamp.valueOf("2026-01-01 00:00:00").getTime();

    private VisualBpmnGenerator() {
    }

    public static String bpmnEntryName(String processDefinitionKey) {
        return processDefinitionKey + ".bpmn20.xml";
    }

    /** 兼容 #572 入口：顺序审批节点。 */
    public static String toBpmnXml(String processDefinitionKey, List<ProcessDesignDefinition.Node> nodes) {
        List<ProcessDesignDefinition.DesignNode> designNodes = new ArrayList<>(nodes);
        return toBpmnXml(processDefinitionKey,
                new ProcessDesignDefinition.Definition(ProcessDesignDefinition.SUPPORTED_VERSION, designNodes));
    }

    /** 可视化设计定义（可含条件分支）→ 确定性 BPMN XML。 */
    public static String toBpmnXml(String processDefinitionKey, ProcessDesignDefinition.Definition definition) {
        Emitter emitter = new Emitter();
        emitter.sequence(definition.nodes(), "__start", "__end", null);
        boolean countersign = ProcessDesignDefinition.approvalNodes(definition.nodes()).stream()
                .anyMatch(node -> ApprovalMode.COUNTERSIGN.name().equals(node.approvalMode()));
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\"\n");
        xml.append("             xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n");
        if (countersign) {
            xml.append("             xmlns:flowable=\"http://flowable.org/bpmn\"\n");
        }
        xml.append("             targetNamespace=\"http://bpmn.io/schema/bpmn\">\n");
        xml.append("  <process id=\"").append(escape(processDefinitionKey))
                .append("\" isExecutable=\"true\">\n");
        xml.append("    <startEvent id=\"__start\"/>\n");
        xml.append(emitter.elements);
        xml.append("    <endEvent id=\"__end\"/>\n");
        xml.append(emitter.flows);
        xml.append("  </process>\n");
        xml.append("</definitions>\n");
        return xml.toString();
    }

    /** 兼容 #572 入口：顺序审批节点 → zip。 */
    public static byte[] toZipBytes(String processDefinitionKey, List<ProcessDesignDefinition.Node> nodes)
            throws IOException {
        List<ProcessDesignDefinition.DesignNode> designNodes = new ArrayList<>(nodes);
        return toZipBytes(processDefinitionKey,
                new ProcessDesignDefinition.Definition(ProcessDesignDefinition.SUPPORTED_VERSION, designNodes));
    }

    public static byte[] toZipBytes(String processDefinitionKey, ProcessDesignDefinition.Definition definition)
            throws IOException {
        String xml = toBpmnXml(processDefinitionKey, definition);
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

    private static final class Emitter {
        private final StringBuilder elements = new StringBuilder();
        private final StringBuilder flows = new StringBuilder();
        private int flowSequence = 0;

        /**
         * 顺序输出一段节点：从 {@code from} 进入，最后一个节点流向 {@code tail}（可为 null 则不补尾流）。
         * {@code firstCondition} 只挂在离开 {@code from} 的第一条流上（条件分支入口）。
         *
         * @return 本段创建的第一条序列流 id；未创建流返回 null
         */
        String sequence(
                List<ProcessDesignDefinition.DesignNode> nodes,
                String from,
                String tail,
                String firstCondition) {
            String current = from;
            String pendingCondition = firstCondition;
            String firstFlowId = null;
            if (nodes == null || nodes.isEmpty()) {
                if (tail != null) {
                    firstFlowId = addFlow(current, tail, pendingCondition);
                }
                return firstFlowId;
            }
            for (ProcessDesignDefinition.DesignNode node : nodes) {
                if (node instanceof ProcessDesignDefinition.Node approval) {
                    if (ApprovalMode.COUNTERSIGN.name().equals(approval.approvalMode())) {
                        // 会签节点（#599）：进入节点时由 countersignRoster 按冻结规则与当时组织解析
                        // 名单，生成并行多实例任务；名单冻结在流程变量里，后续组织变化不增减。
                        elements.append("    <userTask id=\"").append(escape(approval.id()))
                                .append("\" name=\"").append(escape(approval.name()))
                                .append("\" flowable:assignee=\"${countersignApprover}\">\n");
                        elements.append("      <multiInstanceLoopCharacteristics isSequential=\"false\"")
                                .append(" flowable:collection=\"${countersignRoster.resolve(execution, '")
                                .append(approval.id())
                                .append("')}\" flowable:elementVariable=\"countersignApprover\"/>\n");
                        elements.append("    </userTask>\n");
                    } else {
                        elements.append("    <userTask id=\"").append(escape(approval.id()))
                                .append("\" name=\"").append(escape(approval.name())).append("\"/>\n");
                    }
                    String flowId = addFlow(current, approval.id(), pendingCondition);
                    if (firstFlowId == null) firstFlowId = flowId;
                    pendingCondition = null;
                    current = approval.id();
                } else if (node instanceof ProcessDesignDefinition.ConditionNode condition) {
                    String branchFirstFlow = emitCondition(condition, current, pendingCondition);
                    if (firstFlowId == null) firstFlowId = branchFirstFlow;
                    pendingCondition = null;
                    current = "__merge_" + condition.id();
                } else if (node instanceof ProcessDesignDefinition.ParallelNode parallel) {
                    String parallelFirstFlow = emitParallel(parallel, current, pendingCondition);
                    if (firstFlowId == null) firstFlowId = parallelFirstFlow;
                    pendingCondition = null;
                    current = "__merge_" + parallel.id();
                }
            }
            if (tail != null) {
                String flowId = addFlow(current, tail, pendingCondition);
                if (firstFlowId == null) firstFlowId = flowId;
            }
            return firstFlowId;
        }

        private String emitCondition(
                ProcessDesignDefinition.ConditionNode condition,
                String from,
                String incomingCondition) {
            String splitId = "__split_" + condition.id();
            String mergeId = "__merge_" + condition.id();
            String entryFlow = addFlow(from, splitId, incomingCondition);
            for (ProcessDesignDefinition.Branch branch : condition.branches()) {
                String expression = "${conditionRoute.isSelected(execution, '"
                        + condition.id() + "', '" + branch.id() + "')}";
                sequence(branch.nodes(), splitId, mergeId, expression);
            }
            String defaultFlowId;
            ProcessDesignDefinition.DefaultBranch defaultBranch = condition.defaultBranch();
            if (defaultBranch == null) {
                // 发布校验已拒绝缺默认分支；生成器仍给确定性兜底流，避免悬空网关。
                defaultFlowId = addFlow(splitId, mergeId, null);
            } else {
                defaultFlowId = sequence(defaultBranch.nodes(), splitId, mergeId, null);
            }
            elements.append("    <exclusiveGateway id=\"").append(escape(splitId))
                    .append("\" default=\"").append(escape(defaultFlowId)).append("\"/>\n");
            elements.append("    <exclusiveGateway id=\"").append(escape(mergeId)).append("\"/>\n");
            return entryFlow;
        }

        /**
         * 并行节点（#600）：并行网关 fork 到各路径，所有路径完成后在并行网关 join 汇合，
         * 汇合后继续公共节点。路径内可含顺序审批、会签多实例与条件分支。
         */
        private String emitParallel(
                ProcessDesignDefinition.ParallelNode parallel,
                String from,
                String incomingCondition) {
            String splitId = "__split_" + parallel.id();
            String mergeId = "__merge_" + parallel.id();
            String entryFlow = addFlow(from, splitId, incomingCondition);
            if (parallel.paths().isEmpty()) {
                // 发布校验已拒绝少于两条路径；生成器仍给确定性兜底流，避免悬空网关。
                addFlow(splitId, mergeId, null);
            } else {
                for (ProcessDesignDefinition.ParallelPath path : parallel.paths()) {
                    sequence(path.nodes(), splitId, mergeId, null);
                }
            }
            elements.append("    <parallelGateway id=\"").append(escape(splitId)).append("\"/>\n");
            elements.append("    <parallelGateway id=\"").append(escape(mergeId)).append("\"/>\n");
            return entryFlow;
        }

        private String addFlow(String source, String target, String conditionExpression) {
            String flowId = "__flow_" + flowSequence++;
            flows.append("    <sequenceFlow id=\"").append(flowId)
                    .append("\" sourceRef=\"").append(escape(source))
                    .append("\" targetRef=\"").append(escape(target)).append("\"");
            if (conditionExpression == null) {
                flows.append("/>\n");
            } else {
                flows.append(">\n");
                flows.append("      <conditionExpression xsi:type=\"tFormalExpression\"><![CDATA[")
                        .append(conditionExpression).append("]]></conditionExpression>\n");
                flows.append("    </sequenceFlow>\n");
            }
            return flowId;
        }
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
