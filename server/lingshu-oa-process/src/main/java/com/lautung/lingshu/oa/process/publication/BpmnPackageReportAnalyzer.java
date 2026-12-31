package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.model.process.ProcessApproverRule;
import com.lautung.lingshu.oa.vo.process.PackageApprovalNodeVo;
import com.lautung.lingshu.oa.vo.process.PackageApproverRuleVo;
import com.lautung.lingshu.oa.vo.process.PackageConditionBranchVo;
import com.lautung.lingshu.oa.vo.process.PackageLimitationVo;
import com.lautung.lingshu.oa.vo.process.PackageNodeRefVo;
import com.lautung.lingshu.oa.vo.process.PackageParallelStructureVo;
import com.lautung.lingshu.oa.vo.process.PackageUnsupportedNodeVo;
import com.lautung.lingshu.oa.vo.process.ProcessPackageReportVo;
import org.flowable.bpmn.model.Activity;
import org.flowable.bpmn.model.AdhocSubProcess;
import org.flowable.bpmn.model.BoundaryEvent;
import org.flowable.bpmn.model.BusinessRuleTask;
import org.flowable.bpmn.model.CallActivity;
import org.flowable.bpmn.model.ComplexGateway;
import org.flowable.bpmn.model.EndEvent;
import org.flowable.bpmn.model.Event;
import org.flowable.bpmn.model.EventDefinition;
import org.flowable.bpmn.model.EventGateway;
import org.flowable.bpmn.model.EventSubProcess;
import org.flowable.bpmn.model.ExclusiveGateway;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.FlowElementsContainer;
import org.flowable.bpmn.model.FlowNode;
import org.flowable.bpmn.model.Gateway;
import org.flowable.bpmn.model.InclusiveGateway;
import org.flowable.bpmn.model.IntermediateCatchEvent;
import org.flowable.bpmn.model.ManualTask;
import org.flowable.bpmn.model.MultiInstanceLoopCharacteristics;
import org.flowable.bpmn.model.ParallelGateway;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.ReceiveTask;
import org.flowable.bpmn.model.ScriptTask;
import org.flowable.bpmn.model.SendTask;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.bpmn.model.ServiceTask;
import org.flowable.bpmn.model.StartEvent;
import org.flowable.bpmn.model.SubProcess;
import org.flowable.bpmn.model.Task;
import org.flowable.bpmn.model.TerminateEventDefinition;
import org.flowable.bpmn.model.ThrowEvent;
import org.flowable.bpmn.model.TimerEventDefinition;
import org.flowable.bpmn.model.Transaction;
import org.flowable.bpmn.model.UserTask;
import org.springframework.util.StringUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * 上传流程包结构分析（#610，P8b）：纯函数 module。只读取 BPMN 结构并生成报告，
 * 不修改流程、不模拟业务路径、不参与上传/审批人检查/发布校验/执行——实际可执行性
 * 仍由原有入口决定。报告明确区分「结构分析」与「实际可执行性」。
 */
public final class BpmnPackageReportAnalyzer {

    public static final String CATEGORY_PARALLEL = "PARALLEL";
    public static final String CATEGORY_TIMER = "TIMER";
    public static final String CATEGORY_EVENT = "EVENT";
    public static final String CATEGORY_BOUNDARY_EVENT = "BOUNDARY_EVENT";
    public static final String CATEGORY_SUBPROCESS = "SUBPROCESS";
    public static final String CATEGORY_CALL_ACTIVITY = "CALL_ACTIVITY";
    public static final String CATEGORY_AUTOMATIC_TASK = "AUTOMATIC_TASK";
    public static final String CATEGORY_GATEWAY = "GATEWAY";
    public static final String CATEGORY_MULTI_INSTANCE = "MULTI_INSTANCE";
    public static final String CATEGORY_OTHER = "OTHER";

    private static final String PARALLEL_REASON =
            "流程包使用并行网关（parallelGateway）；可视化设计器仅在顶层支持并行路径（不支持并行嵌套），"
                    + "且不提供 BPMN 自动转换，需按设计器支持的并行结构人工重建。";
    private static final String MULTI_INSTANCE_APPROVAL_REASON =
            "审批节点使用 BPMN 多实例（multiInstance）；可视化设计器仅支持节点级会签配置（全员同意），"
                    + "不能自动转换该多实例配置，需人工重建。";
    private static final String MULTI_INSTANCE_ACTIVITY_REASON =
            "活动使用 BPMN 多实例（multiInstance）；可视化设计器不能自动转换该多实例配置。";
    private static final String CONDITION_EXPRESSION_REASON =
            "可视化设计器按条件字段配置分支，不支持直接导入 BPMN 条件表达式，需人工重建。";
    private static final String MISSING_CONDITION_REASON =
            "非默认分支缺少条件表达式；可视化设计器要求每个非默认分支配置条件组/判断条件，只有唯一默认分支可无条件。";
    private static final String CANDIDATE_APPROVER_NOTE =
            "流程包使用 BPMN 候选人/候选组配置；可视化设计器以审批人规则表达，不能自动转换。";

    private BpmnPackageReportAnalyzer() {
    }

    /**
     * 分析流程 zip 结构。解析不出 BPMN 时不抛异常，而是把原因写入 {@code parseError}，
     * 让上传响应与模板详情都能展示「为什么没有结构报告」。
     */
    public static ProcessPackageReportVo analyze(
            byte[] zipBytes, String processDefinitionKey, List<ProcessApproverRule> rules) {
        ProcessPackageReportVo report = new ProcessPackageReportVo();
        report.getLimitations().addAll(defaultLimitations());
        Process process;
        try {
            process = BpmnProcessSelector.select(zipBytes, processDefinitionKey);
        } catch (IllegalArgumentException unparsable) {
            report.setParseError(unparsable.getMessage());
            report.getSummary().setDesignerExpressible(false);
            return report;
        }
        report.setProcessDefinitionKey(process.getId());
        report.setProcessName(emptyToNull(process.getName()));
        new Analysis(report, process, rules == null ? List.of() : rules).run();
        return report;
    }

    private static List<PackageLimitationVo> defaultLimitations() {
        List<PackageLimitationVo> items = new ArrayList<>();
        items.add(limitation("NO_AUTO_CONVERSION",
                "可视化设计器不提供 BPMN 自动转换或双向转换；上传包结构仅供评估人工重建成本。"));
        items.add(limitation("NO_FREE_CONNECTIONS",
                "可视化设计器只支持顺序审批、条件分支与默认分支，不支持自由连线、循环和跨分支跳转。"));
        items.add(limitation("CONDITION_EXPRESSION",
                "可视化设计器按条件字段配置条件分支，不能直接导入 BPMN 条件表达式。"));
        items.add(limitation("NO_PARALLEL_GATEWAY",
                "可视化设计器仅在顶层支持并行路径（不支持并行嵌套），不能直接导入 BPMN 并行网关结构，需人工重建。"));
        items.add(limitation("NO_TIMER_EVENT",
                "可视化设计器不支持定时器事件、消息/信号等事件节点及边界事件。"));
        items.add(limitation("NO_SUBPROCESS",
                "可视化设计器不支持子流程与调用活动。"));
        items.add(limitation("NO_AUTOMATIC_TASK",
                "可视化设计器不支持服务任务、脚本任务等自动任务。"));
        items.add(limitation("STRUCTURAL_ONLY",
                "结构分析不模拟上传包业务路径，也不判定或改变实际可执行性。"));
        return items;
    }

    private static PackageLimitationVo limitation(String code, String message) {
        PackageLimitationVo item = new PackageLimitationVo();
        item.setCode(code);
        item.setMessage(message);
        return item;
    }

    private static final class Analysis {
        private final ProcessPackageReportVo report;
        private final Process process;
        private final Map<String, ProcessApproverRule> rulesByKey = new LinkedHashMap<>();
        private final List<FlowElement> elements = new ArrayList<>();
        private final List<SequenceFlow> flows = new ArrayList<>();
        private final Map<String, FlowElement> elementsById = new LinkedHashMap<>();
        private final Set<String> seenIds = new LinkedHashSet<>();
        private final Map<String, String> elementContainer = new LinkedHashMap<>();
        private final Map<String, String> flowContainer = new LinkedHashMap<>();
        private final Set<String> topologyReportedNodes = new LinkedHashSet<>();

        private Analysis(ProcessPackageReportVo report, Process process, List<ProcessApproverRule> rules) {
            this.report = report;
            this.process = process;
            for (ProcessApproverRule rule : rules) {
                if (rule != null && StringUtils.hasText(rule.getTaskDefinitionKey())
                        && !rulesByKey.containsKey(rule.getTaskDefinitionKey())) {
                    rulesByKey.put(rule.getTaskDefinitionKey(), rule);
                }
            }
        }

        private void run() {
            collect(process, process.getId());
            addActivityBoundaryEvents();
            for (FlowElement element : elements) {
                if (element instanceof UserTask task) {
                    handleUserTask(task);
                } else if (element instanceof ExclusiveGateway gateway) {
                    handleExclusiveGateway(gateway);
                } else if (element instanceof ParallelGateway gateway) {
                    handleParallelGateway(gateway);
                } else {
                    handleOtherElement(element);
                }
            }
            checkTopology();
            finishSummary();
        }

        private void collect(FlowElementsContainer container, String containerId) {
            for (FlowElement element : container.getFlowElements()) {
                if (element instanceof SequenceFlow flow) {
                    if (seenIds.add("flow:" + flow.getId())) {
                        flows.add(flow);
                        if (flow.getId() != null) {
                            flowContainer.put(flow.getId(), containerId);
                        }
                    }
                    continue;
                }
                String id = element.getId();
                if (id != null && !seenIds.add(id)) {
                    continue;
                }
                elements.add(element);
                if (id != null) {
                    elementsById.put(id, element);
                    elementContainer.put(id, containerId);
                }
                if (element instanceof SubProcess subProcess) {
                    collect(subProcess, subProcess.getId());
                }
            }
        }

        /** 边界事件挂在活动上，个别转换器可能不把它放进容器的 flowElement 列表。 */
        private void addActivityBoundaryEvents() {
            for (FlowElement element : new ArrayList<>(elements)) {
                if (!(element instanceof Activity activity)) {
                    continue;
                }
                for (BoundaryEvent boundary : activity.getBoundaryEvents()) {
                    String id = boundary.getId();
                    if (id != null && !seenIds.add(id)) {
                        continue;
                    }
                    elements.add(boundary);
                    if (id != null) {
                        elementsById.put(id, boundary);
                        String activityContainer = elementContainer.get(activity.getId());
                        if (activityContainer != null) {
                            elementContainer.put(id, activityContainer);
                        }
                    }
                }
            }
        }

        // ------------------------------------------------------------------
        // 审批节点与审批人配置
        // ------------------------------------------------------------------

        private void handleUserTask(UserTask task) {
            PackageApprovalNodeVo node = new PackageApprovalNodeVo();
            node.setNodeId(task.getId());
            node.setNodeName(emptyToNull(task.getName()));
            node.setNodeType("userTask");
            node.setBpmnAssignee(emptyToNull(task.getAssignee()));
            node.setBpmnCandidateUsers(copyList(task.getCandidateUsers()));
            node.setBpmnCandidateGroups(copyList(task.getCandidateGroups()));

            ProcessApproverRule rule = rulesByKey.get(task.getId());
            if (rule != null) {
                PackageApproverRuleVo ruleVo = new PackageApproverRuleVo();
                ruleVo.setSourceType(rule.getSourceType());
                ruleVo.setTargetId(rule.getTargetId());
                node.setApproverRule(ruleVo);
                node.setApproverSource("RULE");
            } else if (node.getBpmnAssignee() != null) {
                node.setApproverSource("BPMN_ASSIGNEE");
            } else if (!node.getBpmnCandidateUsers().isEmpty()
                    || !node.getBpmnCandidateGroups().isEmpty()) {
                node.setApproverSource("BPMN_CANDIDATE");
                node.setDesignerNote(CANDIDATE_APPROVER_NOTE);
            } else {
                node.setApproverSource("MISSING");
            }

            MultiInstanceLoopCharacteristics loop = task.getLoopCharacteristics();
            if (loop != null) {
                node.setDesignerNote(MULTI_INSTANCE_APPROVAL_REASON);
                addMultiInstance(task, loop, MULTI_INSTANCE_APPROVAL_REASON);
                addUnsupported(task, CATEGORY_MULTI_INSTANCE,
                        MULTI_INSTANCE_APPROVAL_REASON, multiInstanceDetail(loop));
            }
            report.getApprovalNodes().add(node);
        }

        // ------------------------------------------------------------------
        // 条件分支
        // ------------------------------------------------------------------

        private void handleExclusiveGateway(ExclusiveGateway gateway) {
            List<SequenceFlow> outgoing = outgoingFlows(gateway);
            // 评审 5107757292：纯汇合网关（多入向、单出向）不是分流网关，不统计条件分支。
            if (outgoing.size() <= 1) {
                return;
            }
            for (SequenceFlow flow : outgoing) {
                PackageConditionBranchVo branch = new PackageConditionBranchVo();
                branch.setGatewayId(gateway.getId());
                branch.setGatewayName(emptyToNull(gateway.getName()));
                branch.setGatewayType("exclusiveGateway");
                branch.setFlowId(flow.getId());
                branch.setFlowName(emptyToNull(flow.getName()));
                String expression = emptyToNull(flow.getConditionExpression());
                branch.setConditionExpression(expression);
                boolean defaultBranch = gateway.getDefaultFlow() != null
                        && gateway.getDefaultFlow().equals(flow.getId());
                branch.setDefaultBranch(defaultBranch);
                FlowElement target = targetOf(flow);
                if (target != null) {
                    branch.setTargetId(target.getId());
                    branch.setTargetName(emptyToNull(target.getName()));
                    branch.setTargetType(typeName(target));
                } else if (StringUtils.hasText(flow.getTargetRef())) {
                    branch.setTargetId(flow.getTargetRef());
                }
                if (expression != null) {
                    branch.setDesignerExpressible(false);
                    branch.setReason(CONDITION_EXPRESSION_REASON);
                } else if (defaultBranch) {
                    branch.setDesignerExpressible(true);
                } else {
                    // 评审 5107757292：设计器保存校验要求非默认分支必须有条件组，无条件非默认分支不可直接表达。
                    branch.setDesignerExpressible(false);
                    branch.setReason(MISSING_CONDITION_REASON);
                }
                report.getConditionBranches().add(branch);
            }
        }

        // ------------------------------------------------------------------
        // 并行结构
        // ------------------------------------------------------------------

        private void handleParallelGateway(ParallelGateway gateway) {
            List<SequenceFlow> outgoing = outgoingFlows(gateway);
            int incomingCount = incomingFlows(gateway).size();
            PackageParallelStructureVo structure = new PackageParallelStructureVo();
            structure.setStructureId(gateway.getId());
            structure.setName(emptyToNull(gateway.getName()));
            structure.setKind("PARALLEL_GATEWAY");
            structure.setElementType("parallelGateway");
            structure.setRole(outgoing.size() > 1 ? "FORK"
                    : incomingCount > 1 ? "JOIN" : "GATEWAY");
            for (SequenceFlow flow : outgoing) {
                structure.getBranchTargets().add(nodeRef(targetOf(flow), flow.getTargetRef()));
            }
            structure.setDesignerExpressible(false);
            structure.setReason(PARALLEL_REASON);
            report.getParallelStructures().add(structure);
            addUnsupported(gateway, CATEGORY_PARALLEL, PARALLEL_REASON,
                    structure.getRole() + "（入向 " + incomingCount + "，出向 " + outgoing.size() + "）");
        }

        private void addMultiInstance(Activity activity, MultiInstanceLoopCharacteristics loop, String reason) {
            PackageParallelStructureVo structure = new PackageParallelStructureVo();
            structure.setStructureId(activity.getId());
            structure.setName(emptyToNull(activity.getName()));
            structure.setKind("MULTI_INSTANCE");
            structure.setElementType(typeName(activity));
            structure.setRole("MULTI_INSTANCE");
            structure.setSequential(loop.isSequential());
            structure.setCollection(emptyToNull(collectionOf(loop)));
            structure.setLoopCardinality(emptyToNull(loop.getLoopCardinality()));
            structure.setCompletionCondition(emptyToNull(loop.getCompletionCondition()));
            structure.setDesignerExpressible(false);
            structure.setReason(reason);
            report.getParallelStructures().add(structure);
        }

        // ------------------------------------------------------------------
        // 不支持的节点
        // ------------------------------------------------------------------

        private static final List<ElementRule> OTHER_ELEMENT_RULES = List.of(
                rule(StartEvent.class, Analysis::handleStartEvent),
                rule(EndEvent.class, Analysis::handleEndEvent),
                rule(BoundaryEvent.class, Analysis::handleBoundaryEvent),
                rule(IntermediateCatchEvent.class, Analysis::handleIntermediateCatchEvent),
                rule(ThrowEvent.class, Analysis::handleThrowEvent),
                rule(SubProcess.class, Analysis::handleSubProcess),
                rule(CallActivity.class, (analysis, activity) -> analysis.addUnsupported(activity,
                        CATEGORY_CALL_ACTIVITY, "可视化设计器不支持调用活动（callActivity），不能自动转换。", null)),
                rule(ScriptTask.class, (analysis, task) -> analysis.addUnsupported(task,
                        CATEGORY_AUTOMATIC_TASK, "可视化设计器不支持脚本任务（scriptTask），不能自动转换。", null)),
                rule(ServiceTask.class, (analysis, task) -> analysis.addUnsupported(task,
                        CATEGORY_AUTOMATIC_TASK,
                        "可视化设计器不支持服务任务/自动任务（serviceTask），不能自动转换。", null)),
                rule(SendTask.class, (analysis, task) -> analysis.addUnsupported(task,
                        CATEGORY_AUTOMATIC_TASK, "可视化设计器不支持发送任务（sendTask），不能自动转换。", null)),
                rule(ReceiveTask.class, (analysis, task) -> analysis.addUnsupported(task,
                        CATEGORY_AUTOMATIC_TASK, "可视化设计器不支持接收任务（receiveTask），不能自动转换。", null)),
                rule(ManualTask.class, (analysis, task) -> analysis.addUnsupported(task,
                        CATEGORY_AUTOMATIC_TASK, "可视化设计器不支持手工任务（manualTask），不能自动转换。", null)),
                rule(BusinessRuleTask.class, (analysis, task) -> analysis.addUnsupported(task,
                        CATEGORY_AUTOMATIC_TASK,
                        "可视化设计器不支持业务规则任务（businessRuleTask），不能自动转换。", null)),
                rule(InclusiveGateway.class, (analysis, gateway) -> analysis.addUnsupported(gateway,
                        CATEGORY_GATEWAY,
                        "可视化设计器不支持包容网关（inclusiveGateway），仅支持排他条件分支与默认分支。",
                        analysis.gatewayOutgoingDetail(gateway))),
                rule(ComplexGateway.class, (analysis, gateway) -> analysis.addUnsupported(gateway,
                        CATEGORY_GATEWAY, "可视化设计器不支持复杂网关（complexGateway），不能自动转换。",
                        analysis.gatewayOutgoingDetail(gateway))),
                rule(EventGateway.class, (analysis, gateway) -> analysis.addUnsupported(gateway,
                        CATEGORY_GATEWAY, "可视化设计器不支持事件网关（eventGateway），不能自动转换。", null)),
                rule(Task.class, Analysis::handleGenericTask));

        private static <T extends FlowElement> ElementRule rule(
                Class<T> type, BiConsumer<Analysis, T> handler) {
            return new ElementRule(type, (analysis, element) ->
                    handler.accept(analysis, type.cast(element)));
        }

        private record ElementRule(Class<?> type, BiConsumer<Analysis, FlowElement> handler) {
            private boolean matches(FlowElement element) {
                return type.isInstance(element);
            }

            private void handle(Analysis analysis, FlowElement element) {
                handler.accept(analysis, element);
            }
        }

        private void handleOtherElement(FlowElement element) {
            for (ElementRule rule : OTHER_ELEMENT_RULES) {
                if (rule.matches(element)) {
                    rule.handle(this, element);
                    return;
                }
            }
            if (element instanceof FlowNode) {
                addUnsupported(element, CATEGORY_OTHER,
                        "可视化设计器不支持节点类型（" + typeName(element) + "），不能自动转换。", null);
            }
        }

        private void handleStartEvent(StartEvent start) {
            if (!start.getEventDefinitions().isEmpty()) {
                handleEvent(start);
            }
        }

        private void handleEndEvent(EndEvent end) {
            if (!end.getEventDefinitions().isEmpty()) {
                handleEvent(end);
            }
        }

        private void handleBoundaryEvent(BoundaryEvent boundary) {
            handleEvent(boundary);
        }

        private void handleIntermediateCatchEvent(IntermediateCatchEvent catchEvent) {
            if (catchEvent.getEventDefinitions().isEmpty()) {
                addUnsupported(catchEvent, CATEGORY_EVENT,
                        "可视化设计器不支持中间事件（intermediateCatchEvent），不能自动转换。", null);
            } else {
                handleEvent(catchEvent);
            }
        }

        private void handleThrowEvent(ThrowEvent throwEvent) {
            if (throwEvent.getEventDefinitions().isEmpty()) {
                addUnsupported(throwEvent, CATEGORY_EVENT,
                        "可视化设计器不支持中间抛出事件（" + typeName(throwEvent) + "），不能自动转换。", null);
            } else {
                handleEvent(throwEvent);
            }
        }

        private void handleSubProcess(SubProcess subProcess) {
            String type = typeName(subProcess);
            addUnsupported(subProcess, CATEGORY_SUBPROCESS,
                    "可视化设计器不支持子流程（" + type + "），不能自动转换，需人工重建。", null);
            MultiInstanceLoopCharacteristics loop = subProcess.getLoopCharacteristics();
            if (loop != null) {
                addMultiInstance(subProcess, loop, MULTI_INSTANCE_ACTIVITY_REASON);
            }
        }

        private void handleGenericTask(Task task) {
            addUnsupported(task, CATEGORY_AUTOMATIC_TASK,
                    "可视化设计器不支持该任务类型（" + typeName(task) + "），不能自动转换。", null);
            if (task.getLoopCharacteristics() != null) {
                addMultiInstance(task, task.getLoopCharacteristics(), MULTI_INSTANCE_ACTIVITY_REASON);
            }
        }

        private void handleEvent(Event event) {
            boolean timer = event.getEventDefinitions().stream()
                    .anyMatch(definition -> definition instanceof TimerEventDefinition);
            boolean terminate = event.getEventDefinitions().stream()
                    .anyMatch(definition -> definition instanceof TerminateEventDefinition);
            String type = typeName(event);
            String detail = eventDetail(event);
            if (timer) {
                String reason = event instanceof BoundaryEvent
                        ? "可视化设计器不支持定时器事件（timer）与边界事件，不能自动转换。"
                        : "可视化设计器不支持定时器事件（timer），不能自动转换。";
                addUnsupported(event, CATEGORY_TIMER, reason, detail);
            } else if (event instanceof BoundaryEvent) {
                addUnsupported(event, CATEGORY_BOUNDARY_EVENT,
                        "可视化设计器不支持边界事件（boundaryEvent），不能自动转换。", detail);
            } else if (terminate) {
                addUnsupported(event, CATEGORY_EVENT,
                        "可视化设计器不支持终止结束事件（terminateEventDefinition），不能自动转换。", detail);
            } else {
                addUnsupported(event, CATEGORY_EVENT,
                        "可视化设计器不支持事件节点（" + type + "：" + detail + "），不能自动转换。", detail);
            }
        }

        private void addUnsupported(FlowElement element, String category, String reason, String detail) {
            PackageUnsupportedNodeVo node = new PackageUnsupportedNodeVo();
            node.setNodeId(element.getId());
            node.setNodeName(emptyToNull(element.getName()));
            node.setNodeType(typeName(element));
            node.setCategory(category);
            node.setReason(reason);
            node.setDetail(detail);
            report.getUnsupportedNodes().add(node);
        }

        // ------------------------------------------------------------------
        // 辅助
        // ------------------------------------------------------------------

        private List<SequenceFlow> outgoingFlows(FlowNode node) {
            List<SequenceFlow> outgoing = flows.stream()
                    .filter(flow -> node.getId() != null && node.getId().equals(flow.getSourceRef()))
                    .toList();
            if (!outgoing.isEmpty()) {
                return outgoing;
            }
            return node.getOutgoingFlows() == null ? List.of() : node.getOutgoingFlows();
        }

        private List<SequenceFlow> incomingFlows(FlowNode node) {
            List<SequenceFlow> incoming = flows.stream()
                    .filter(flow -> node.getId() != null && node.getId().equals(flow.getTargetRef()))
                    .toList();
            if (!incoming.isEmpty()) {
                return incoming;
            }
            return node.getIncomingFlows() == null ? List.of() : node.getIncomingFlows();
        }

        private FlowElement targetOf(SequenceFlow flow) {
            if (flow.getTargetFlowElement() != null) {
                return flow.getTargetFlowElement();
            }
            if (StringUtils.hasText(flow.getTargetRef())) {
                FlowElement element = elementsById.get(flow.getTargetRef());
                if (element != null) {
                    return element;
                }
                return process.getFlowElement(flow.getTargetRef(), true);
            }
            return null;
        }

        private static PackageNodeRefVo nodeRef(FlowElement element, String fallbackId) {
            PackageNodeRefVo ref = new PackageNodeRefVo();
            if (element != null) {
                ref.setNodeId(element.getId());
                ref.setNodeName(emptyToNull(element.getName()));
                ref.setNodeType(typeName(element));
            } else {
                ref.setNodeId(fallbackId);
            }
            return ref;
        }

        /** 包容/复杂网关出向分支条件表达式明细（评审 5107757301）：避免维护者还需另开 XML 看条件。 */
        private String gatewayOutgoingDetail(FlowNode gateway) {
            List<String> parts = new ArrayList<>();
            for (SequenceFlow flow : outgoingFlows(gateway)) {
                String flowLabel = flow.getId();
                if (StringUtils.hasText(flow.getName())) {
                    flowLabel = flowLabel + "(" + flow.getName() + ")";
                }
                String expression = emptyToNull(flow.getConditionExpression());
                parts.add(flowLabel + "：" + (expression == null ? "无条件" : "条件=" + expression));
            }
            return parts.isEmpty() ? null : String.join("; ", parts);
        }

        /**
         * 连线拓扑检查（评审 5107757301）：设计器只支持顺序审批、条件分支与顶层并行路径，
         * 环路回边、跨容器/跨分支跳转与非网关多路无条件分流都无法直接表达，必须计入
         * unsupportedNodes 并让整体 designerExpressible 为 false，与报告限制说明保持一致。
         */
        private void checkTopology() {
            Map<String, List<SequenceFlow>> outgoingByNode = new HashMap<>();
            for (SequenceFlow flow : flows) {
                if (StringUtils.hasText(flow.getSourceRef())) {
                    outgoingByNode.computeIfAbsent(flow.getSourceRef(), key -> new ArrayList<>()).add(flow);
                }
            }
            checkCycles(outgoingByNode);
            checkCrossContainerFlows();
            checkFreeFanout();
            checkCrossBranchJumps(outgoingByNode);
        }

        private void checkCycles(Map<String, List<SequenceFlow>> outgoingByNode) {
            Set<String> visited = new HashSet<>();
            Set<String> inStack = new HashSet<>();
            for (FlowElement element : elements) {
                String id = element.getId();
                if (id != null && !visited.contains(id)) {
                    depthFirstCycles(id, outgoingByNode, visited, inStack);
                }
            }
        }

        private void depthFirstCycles(String nodeId,
                                      Map<String, List<SequenceFlow>> outgoingByNode,
                                      Set<String> visited,
                                      Set<String> inStack) {
            visited.add(nodeId);
            inStack.add(nodeId);
            for (SequenceFlow flow : outgoingByNode.getOrDefault(nodeId, List.of())) {
                String targetId = flow.getTargetRef();
                if (!StringUtils.hasText(targetId)) {
                    continue;
                }
                if (inStack.contains(targetId)) {
                    FlowElement source = elementsById.get(nodeId);
                    if (source != null) {
                        addTopologyUnsupported(source,
                                "存在环路/回边（" + nodeId + " → " + targetId
                                        + "）；可视化设计器不支持循环与回退连线，不能直接表达。",
                                "flowId=" + flow.getId());
                    }
                    continue;
                }
                if (!visited.contains(targetId)) {
                    depthFirstCycles(targetId, outgoingByNode, visited, inStack);
                }
            }
            inStack.remove(nodeId);
        }

        private void checkCrossContainerFlows() {
            for (SequenceFlow flow : flows) {
                String flowParent = flowContainer.get(flow.getId());
                String sourceId = flow.getSourceRef();
                String targetId = flow.getTargetRef();
                String sourceParent = sourceId == null ? null : elementContainer.get(sourceId);
                String targetParent = targetId == null ? null : elementContainer.get(targetId);
                boolean crosses = (sourceParent != null && flowParent != null && !sourceParent.equals(flowParent))
                        || (targetParent != null && flowParent != null && !targetParent.equals(flowParent));
                if (!crosses) {
                    continue;
                }
                FlowElement source = sourceId == null ? null : elementsById.get(sourceId);
                if (source != null) {
                    addTopologyUnsupported(source,
                            "存在跨容器连线（" + sourceId + " → " + targetId
                                    + "）；可视化设计器不支持自由连线与跨容器跳转，不能直接表达。",
                            "flowId=" + flow.getId());
                }
            }
        }

        private void checkFreeFanout() {
            for (FlowElement element : elements) {
                if (!(element instanceof FlowNode node) || element instanceof Gateway) {
                    continue;
                }
                List<SequenceFlow> outgoing = outgoingFlows(node);
                if (outgoing.size() <= 1) {
                    continue;
                }
                addTopologyUnsupported(element,
                        "存在多路无条件分流/自由扇出（" + outgoing.size()
                                + " 条出向序列流）；可视化设计器只支持顺序流转、排他条件分支与顶层并行路径，不能直接表达。",
                        "flowIds=" + outgoing.stream().map(SequenceFlow::getId)
                                .collect(java.util.stream.Collectors.joining(",")));
            }
        }

        private void checkCrossBranchJumps(Map<String, List<SequenceFlow>> outgoingByNode) {
            for (FlowElement element : elements) {
                if (!(element instanceof Gateway gateway)) {
                    continue;
                }
                List<SequenceFlow> gatewayOutgoing = outgoingFlows(gateway);
                if (gatewayOutgoing.size() <= 1) {
                    continue;
                }
                List<String> branchEntries = new ArrayList<>();
                Map<String, SequenceFlow> entryFlows = new LinkedHashMap<>();
                for (SequenceFlow flow : gatewayOutgoing) {
                    String targetId = flow.getTargetRef();
                    if (StringUtils.hasText(targetId)) {
                        branchEntries.add(targetId);
                        entryFlows.put(flow.getId(), flow);
                    }
                }
                if (branchEntries.size() <= 1) {
                    continue;
                }
                Map<String, Set<String>> reachableFromEntry = new LinkedHashMap<>();
                for (String entry : branchEntries) {
                    reachableFromEntry.put(entry, reachableFrom(entry, outgoingByNode));
                }
                for (SequenceFlow flow : flows) {
                    if (entryFlows.containsKey(flow.getId())) {
                        continue;
                    }
                    String targetId = flow.getTargetRef();
                    String sourceId = flow.getSourceRef();
                    if (!StringUtils.hasText(targetId) || !StringUtils.hasText(sourceId)
                            || sourceId.equals(gateway.getId()) || targetId.equals(sourceId)) {
                        continue;
                    }
                    if (!branchEntries.contains(targetId)) {
                        continue;
                    }
                    boolean fromOtherBranch = false;
                    for (String entry : branchEntries) {
                        if (entry.equals(targetId)) {
                            continue;
                        }
                        if (sourceId.equals(entry) || reachableFromEntry.get(entry).contains(sourceId)) {
                            fromOtherBranch = true;
                            break;
                        }
                    }
                    if (!fromOtherBranch) {
                        continue;
                    }
                    FlowElement source = elementsById.get(sourceId);
                    if (source != null) {
                        addTopologyUnsupported(source,
                                "存在跨分支跳转（" + sourceId + " → " + targetId
                                        + "）；可视化设计器不支持跨分支连线，不能直接表达。",
                                "flowId=" + flow.getId());
                    }
                }
            }
        }

        private Set<String> reachableFrom(String startId, Map<String, List<SequenceFlow>> outgoingByNode) {
            Set<String> visited = new LinkedHashSet<>();
            Deque<String> queue = new ArrayDeque<>();
            queue.add(startId);
            visited.add(startId);
            while (!queue.isEmpty()) {
                String current = queue.poll();
                for (SequenceFlow flow : outgoingByNode.getOrDefault(current, List.of())) {
                    String next = flow.getTargetRef();
                    if (StringUtils.hasText(next) && visited.add(next)) {
                        queue.add(next);
                    }
                }
            }
            return visited;
        }

        private void addTopologyUnsupported(FlowElement element, String reason, String detail) {
            String id = element.getId();
            if (id != null && !topologyReportedNodes.add(id)) {
                return;
            }
            addUnsupported(element, CATEGORY_OTHER, reason, detail);
        }

        private void finishSummary() {
            int conditionBranches = report.getConditionBranches().size();
            int unsupported = report.getUnsupportedNodes().size();
            report.getSummary().setApprovalNodeCount(report.getApprovalNodes().size());
            report.getSummary().setConditionBranchCount(conditionBranches);
            report.getSummary().setParallelStructureCount(report.getParallelStructures().size());
            report.getSummary().setUnsupportedNodeCount(unsupported);
            boolean expressible = unsupported == 0
                    && report.getConditionBranches().stream()
                    .allMatch(PackageConditionBranchVo::isDesignerExpressible);
            report.getSummary().setDesignerExpressible(expressible);
        }
    }

    // ------------------------------------------------------------------
    // 类型与事件辅助
    // ------------------------------------------------------------------

    static String typeName(FlowElement element) {
        if (element instanceof UserTask) return "userTask";
        if (element instanceof StartEvent) return "startEvent";
        if (element instanceof EndEvent) return "endEvent";
        if (element instanceof BoundaryEvent) return "boundaryEvent";
        if (element instanceof IntermediateCatchEvent) return "intermediateCatchEvent";
        if (element instanceof ThrowEvent) return "throwEvent";
        if (element instanceof ParallelGateway) return "parallelGateway";
        if (element instanceof ExclusiveGateway) return "exclusiveGateway";
        if (element instanceof InclusiveGateway) return "inclusiveGateway";
        if (element instanceof ComplexGateway) return "complexGateway";
        if (element instanceof EventGateway) return "eventGateway";
        if (element instanceof EventSubProcess) return "eventSubProcess";
        if (element instanceof AdhocSubProcess) return "adhocSubProcess";
        if (element instanceof Transaction) return "transaction";
        if (element instanceof SubProcess) return "subProcess";
        if (element instanceof CallActivity) return "callActivity";
        if (element instanceof ScriptTask) return "scriptTask";
        if (element instanceof ServiceTask) return "serviceTask";
        if (element instanceof SendTask) return "sendTask";
        if (element instanceof ReceiveTask) return "receiveTask";
        if (element instanceof ManualTask) return "manualTask";
        if (element instanceof BusinessRuleTask) return "businessRuleTask";
        if (element instanceof Task) return "task";
        if (element instanceof SequenceFlow) return "sequenceFlow";
        return decapitalize(element.getClass().getSimpleName());
    }

    private static String eventDetail(Event event) {
        List<String> parts = new ArrayList<>();
        for (EventDefinition definition : event.getEventDefinitions()) {
            if (definition instanceof TimerEventDefinition timer) {
                List<String> timerParts = new ArrayList<>();
                if (StringUtils.hasText(timer.getTimeDate())) {
                    timerParts.add("timeDate=" + timer.getTimeDate());
                }
                if (StringUtils.hasText(timer.getTimeDuration())) {
                    timerParts.add("timeDuration=" + timer.getTimeDuration());
                }
                if (StringUtils.hasText(timer.getTimeCycle())) {
                    timerParts.add("timeCycle=" + timer.getTimeCycle());
                }
                parts.add("timerEventDefinition(" + String.join(", ", timerParts) + ")");
            } else {
                parts.add(decapitalize(definition.getClass().getSimpleName()));
            }
        }
        return parts.isEmpty() ? null : String.join("; ", parts);
    }

    private static String collectionOf(MultiInstanceLoopCharacteristics loop) {
        if (StringUtils.hasText(loop.getCollectionString())) {
            return loop.getCollectionString();
        }
        return loop.getInputDataItem();
    }

    private static String multiInstanceDetail(MultiInstanceLoopCharacteristics loop) {
        List<String> parts = new ArrayList<>();
        parts.add(loop.isSequential() ? "sequential=true" : "sequential=false");
        String collection = collectionOf(loop);
        if (StringUtils.hasText(collection)) {
            parts.add("collection=" + collection);
        }
        if (StringUtils.hasText(loop.getLoopCardinality())) {
            parts.add("loopCardinality=" + loop.getLoopCardinality());
        }
        if (StringUtils.hasText(loop.getCompletionCondition())) {
            parts.add("completionCondition=" + loop.getCompletionCondition());
        }
        return String.join(", ", parts);
    }

    private static List<String> copyList(List<String> values) {
        return values == null ? new ArrayList<>() : new ArrayList<>(values);
    }

    private static String emptyToNull(String value) {
        return StringUtils.hasText(value) ? value : null;
    }

    private static String decapitalize(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        return Character.toLowerCase(value.charAt(0)) + value.substring(1);
    }
}
