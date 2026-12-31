package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.model.process.ProcessApproverRule;
import com.lautung.lingshu.oa.vo.process.PackageApprovalNodeVo;
import com.lautung.lingshu.oa.vo.process.PackageConditionBranchVo;
import com.lautung.lingshu.oa.vo.process.PackageParallelStructureVo;
import com.lautung.lingshu.oa.vo.process.PackageUnsupportedNodeVo;
import com.lautung.lingshu.oa.vo.process.ProcessPackageReportVo;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 上传流程包结构分析（#610，P8b）：报告列出审批节点、审批人配置、条件分支、并行结构与
 * 可视化设计器无法表达的节点及原因；明确区分结构分析与实际可执行性。
 */
class BpmnPackageReportAnalyzerTest {

    @Test
    void reportsApprovalNodesConditionsParallelStructureAndTimerLimits() throws IOException {
        byte[] zip = zip("parallel-timer.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="parallelTimer" name="并行与定时器样例" isExecutable="true">
                    <startEvent id="start"/>
                    <parallelGateway id="fork" name="并行开始"/>
                    <userTask id="first" name="一审" activiti:assignee="zhangsan"/>
                    <userTask id="second" name="二审" activiti:assignee="lisi"/>
                    <parallelGateway id="join" name="并行汇合"/>
                    <exclusiveGateway id="amountCheck" name="金额分流" default="flowDefault"/>
                    <userTask id="third" name="财务复核"/>
                    <intermediateCatchEvent id="timerWait" name="等待一小时">
                      <timerEventDefinition>
                        <timeDuration>PT1H</timeDuration>
                      </timerEventDefinition>
                    </intermediateCatchEvent>
                    <boundaryEvent id="timeout" name="超时提醒" attachedToRef="first">
                      <timerEventDefinition>
                        <timeDuration>PT30M</timeDuration>
                      </timerEventDefinition>
                    </boundaryEvent>
                    <endEvent id="end"/>
                    <sequenceFlow id="flowStart" sourceRef="start" targetRef="fork"/>
                    <sequenceFlow id="flowForkFirst" sourceRef="fork" targetRef="first"/>
                    <sequenceFlow id="flowForkSecond" sourceRef="fork" targetRef="second"/>
                    <sequenceFlow id="flowFirstJoin" sourceRef="first" targetRef="join"/>
                    <sequenceFlow id="flowSecondJoin" sourceRef="second" targetRef="join"/>
                    <sequenceFlow id="flowJoinCheck" sourceRef="join" targetRef="amountCheck"/>
                    <sequenceFlow id="flowAmount" sourceRef="amountCheck" targetRef="third">
                      <conditionExpression xsi:type="tFormalExpression"
                          xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">${amount &gt; 5000}</conditionExpression>
                    </sequenceFlow>
                    <sequenceFlow id="flowDefault" sourceRef="amountCheck" targetRef="timerWait"/>
                    <sequenceFlow id="flowThirdTimer" sourceRef="third" targetRef="timerWait"/>
                    <sequenceFlow id="flowTimerEnd" sourceRef="timerWait" targetRef="end"/>
                    <sequenceFlow id="flowTimeoutEnd" sourceRef="timeout" targetRef="end"/>
                  </process>
                </definitions>
                """);

        ProcessApproverRule rule = new ProcessApproverRule();
        rule.setTaskDefinitionKey("third");
        rule.setSourceType("ROLE");
        rule.setTargetId(821L);

        ProcessPackageReportVo report =
                BpmnPackageReportAnalyzer.analyze(zip, "parallelTimer", List.of(rule));

        // 结构分析与实际可执行性明确区分。
        assertEquals("STRUCTURAL", report.getAnalysisScope());
        assertEquals("STRUCTURAL", report.getExecution().getAnalysisScope());
        assertTrue(report.getExecution().isStructuralAnalysisOnly());
        assertTrue(report.getExecution().isExecutabilityUnaffected());
        assertTrue(report.getExecution().getNote().contains("实际可执行性"));
        assertEquals("parallelTimer", report.getProcessDefinitionKey());
        assertEquals("并行与定时器样例", report.getProcessName());
        assertNull(report.getParseError());

        // 审批节点与审批人配置：BPMN assignee 与配置规则都呈现。
        assertEquals(3, report.getApprovalNodes().size());
        PackageApprovalNodeVo first = report.getApprovalNodes().get(0);
        assertEquals("first", first.getNodeId());
        assertEquals("一审", first.getNodeName());
        assertEquals("zhangsan", first.getBpmnAssignee());
        assertEquals("BPMN_ASSIGNEE", first.getApproverSource());
        assertNull(first.getApproverRule());
        assertTrue(first.isDesignerSupported());
        PackageApprovalNodeVo third = report.getApprovalNodes().get(2);
        assertEquals("third", third.getNodeId());
        assertEquals("RULE", third.getApproverSource());
        assertNotNull(third.getApproverRule());
        assertEquals("ROLE", third.getApproverRule().getSourceType());
        assertEquals(821L, third.getApproverRule().getTargetId());

        // 条件分支：表达式与默认分支分别列出，并标明设计器表达限制。
        assertEquals(2, report.getConditionBranches().size());
        PackageConditionBranchVo expressionBranch = report.getConditionBranches().get(0);
        assertEquals("amountCheck", expressionBranch.getGatewayId());
        assertEquals("exclusiveGateway", expressionBranch.getGatewayType());
        assertEquals("flowAmount", expressionBranch.getFlowId());
        assertEquals("${amount > 5000}", expressionBranch.getConditionExpression());
        assertFalse(expressionBranch.isDefaultBranch());
        assertFalse(expressionBranch.isDesignerExpressible());
        assertTrue(expressionBranch.getReason().contains("条件表达式"));
        assertEquals("third", expressionBranch.getTargetId());
        PackageConditionBranchVo defaultBranch = report.getConditionBranches().get(1);
        assertEquals("flowDefault", defaultBranch.getFlowId());
        assertTrue(defaultBranch.isDefaultBranch());
        assertTrue(defaultBranch.isDesignerExpressible());

        // 并行结构：fork/join 与分支目标。
        List<PackageParallelStructureVo> parallel = report.getParallelStructures();
        assertEquals(2, parallel.size());
        PackageParallelStructureVo fork = parallel.get(0);
        assertEquals("fork", fork.getStructureId());
        assertEquals("PARALLEL_GATEWAY", fork.getKind());
        assertEquals("FORK", fork.getRole());
        assertEquals(2, fork.getBranchTargets().size());
        assertEquals("first", fork.getBranchTargets().get(0).getNodeId());
        assertEquals("second", fork.getBranchTargets().get(1).getNodeId());
        assertFalse(fork.isDesignerExpressible());
        assertTrue(fork.getReason().contains("并行网关"));
        assertEquals("JOIN", parallel.get(1).getRole());

        // 不支持的节点定位到 id/name/type 并解释原因：并行网关与定时器/边界事件。
        List<PackageUnsupportedNodeVo> unsupported = report.getUnsupportedNodes();
        assertTrue(unsupported.stream().anyMatch(node ->
                "fork".equals(node.getNodeId())
                        && "parallelGateway".equals(node.getNodeType())
                        && "PARALLEL".equals(node.getCategory())
                        && node.getReason().contains("并行网关")));
        PackageUnsupportedNodeVo timer = unsupported.stream()
                .filter(node -> "timerWait".equals(node.getNodeId()))
                .findFirst().orElseThrow();
        assertEquals("intermediateCatchEvent", timer.getNodeType());
        assertEquals("TIMER", timer.getCategory());
        assertTrue(timer.getReason().contains("定时器"));
        assertTrue(timer.getDetail().contains("PT1H"));
        PackageUnsupportedNodeVo boundary = unsupported.stream()
                .filter(node -> "timeout".equals(node.getNodeId()))
                .findFirst().orElseThrow();
        assertEquals("boundaryEvent", boundary.getNodeType());
        assertEquals("TIMER", boundary.getCategory());
        assertTrue(boundary.getReason().contains("边界事件"));

        // 表达限制与摘要。
        assertTrue(report.getLimitations().stream().anyMatch(item ->
                "NO_TIMER_EVENT".equals(item.getCode())));
        assertTrue(report.getLimitations().stream().anyMatch(item ->
                "NO_AUTO_CONVERSION".equals(item.getCode())));
        assertEquals(3, report.getSummary().getApprovalNodeCount());
        assertEquals(2, report.getSummary().getConditionBranchCount());
        assertEquals(2, report.getSummary().getParallelStructureCount());
        assertEquals(unsupported.size(), report.getSummary().getUnsupportedNodeCount());
        assertFalse(report.getSummary().isDesignerExpressible());
    }

    @Test
    void unconditionalNonDefaultBranchIsNotExpressibleAndPureJoinIsNotAConditionBranch() throws IOException {
        byte[] zip = zip("branch-and-join.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="branchJoin" isExecutable="true">
                    <startEvent id="start"/>
                    <exclusiveGateway id="amountGateway" name="金额分流" default="defaultFlow"/>
                    <userTask id="bigAmount" name="大额审批" activiti:assignee="zhangsan"/>
                    <userTask id="noCondition" name="无条件审批" activiti:assignee="lisi"/>
                    <parallelGateway id="fork"/>
                    <userTask id="left" name="左枝" activiti:assignee="zhangsan"/>
                    <userTask id="right" name="右枝" activiti:assignee="lisi"/>
                    <exclusiveGateway id="joinGateway" name="汇合"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="fStart" sourceRef="start" targetRef="amountGateway"/>
                    <sequenceFlow id="condFlow" sourceRef="amountGateway" targetRef="bigAmount">
                      <conditionExpression xsi:type="tFormalExpression">${amount &gt; 100}</conditionExpression>
                    </sequenceFlow>
                    <sequenceFlow id="unconditionalNonDefault" sourceRef="amountGateway" targetRef="noCondition"/>
                    <sequenceFlow id="defaultFlow" sourceRef="amountGateway" targetRef="fork"/>
                    <sequenceFlow id="forkLeft" sourceRef="fork" targetRef="left"/>
                    <sequenceFlow id="forkRight" sourceRef="fork" targetRef="right"/>
                    <sequenceFlow id="leftJoin" sourceRef="left" targetRef="joinGateway"/>
                    <sequenceFlow id="rightJoin" sourceRef="right" targetRef="joinGateway"/>
                    <sequenceFlow id="joinEnd" sourceRef="joinGateway" targetRef="end"/>
                  </process>
                </definitions>
                """);

        ProcessPackageReportVo report = BpmnPackageReportAnalyzer.analyze(zip, "branchJoin", List.of());

        // 排他分流网关：有表达式不可表达；非默认且无条件的非默认分支也不可表达并说明缺条件。
        assertEquals(3, report.getConditionBranches().size());
        PackageConditionBranchVo unconditional = report.getConditionBranches().stream()
                .filter(branch -> "unconditionalNonDefault".equals(branch.getFlowId()))
                .findFirst().orElseThrow();
        assertFalse(unconditional.isDefaultBranch());
        assertFalse(unconditional.isDesignerExpressible());
        assertNotNull(unconditional.getReason());
        assertTrue(unconditional.getReason().contains("缺少条件"), unconditional.getReason());
        PackageConditionBranchVo defaultBranch = report.getConditionBranches().stream()
                .filter(branch -> "defaultFlow".equals(branch.getFlowId()))
                .findFirst().orElseThrow();
        assertTrue(defaultBranch.isDefaultBranch());
        assertTrue(defaultBranch.isDesignerExpressible());
        assertNull(defaultBranch.getReason());
        assertFalse(report.getSummary().isDesignerExpressible());

        // 纯汇合排他网关（多入向单出向）不计入条件分支数量：只有分流网关的 3 条出向流。
        assertTrue(report.getConditionBranches().stream()
                .noneMatch(branch -> "joinGateway".equals(branch.getGatewayId())));
        assertEquals(3, report.getSummary().getConditionBranchCount());
    }

    @Test
    void reportsSubprocessAutomaticTaskGatewayAndMultiInstanceLimits() throws IOException {
        byte[] zip = zip("unsupported.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="unsupportedFlow" isExecutable="true">
                    <startEvent id="start"/>
                    <inclusiveGateway id="anyGateway" name="包容网关"/>
                    <userTask id="multi" name="多人会签">
                      <multiInstanceLoopCharacteristics isSequential="false"
                          flowable:collection="${approvers}" flowable:elementVariable="approver"/>
                    </userTask>
                    <subProcess id="sub" name="子流程">
                      <startEvent id="subStart"/>
                      <serviceTask id="auto" name="自动任务"/>
                      <endEvent id="subEnd"/>
                      <sequenceFlow id="sf1" sourceRef="subStart" targetRef="auto"/>
                      <sequenceFlow id="sf2" sourceRef="auto" targetRef="subEnd"/>
                    </subProcess>
                    <endEvent id="end">
                      <terminateEventDefinition/>
                    </endEvent>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="anyGateway"/>
                    <sequenceFlow id="f2" sourceRef="anyGateway" targetRef="multi"/>
                    <sequenceFlow id="f3" sourceRef="multi" targetRef="sub"/>
                    <sequenceFlow id="f4" sourceRef="sub" targetRef="end"/>
                  </process>
                </definitions>
                """);

        ProcessPackageReportVo report =
                BpmnPackageReportAnalyzer.analyze(zip, "unsupportedFlow", List.of());

        List<PackageUnsupportedNodeVo> unsupported = report.getUnsupportedNodes();
        assertTrue(unsupported.stream().anyMatch(node ->
                "anyGateway".equals(node.getNodeId()) && "GATEWAY".equals(node.getCategory())));
        assertTrue(unsupported.stream().anyMatch(node ->
                "sub".equals(node.getNodeId())
                        && "subProcess".equals(node.getNodeType())
                        && "SUBPROCESS".equals(node.getCategory())
                        && node.getReason().contains("子流程")));
        assertTrue(unsupported.stream().anyMatch(node ->
                "auto".equals(node.getNodeId())
                        && "serviceTask".equals(node.getNodeType())
                        && "AUTOMATIC_TASK".equals(node.getCategory())));
        assertTrue(unsupported.stream().anyMatch(node ->
                "multi".equals(node.getNodeId())
                        && "MULTI_INSTANCE".equals(node.getCategory())
                        && node.getReason().contains("多实例")));
        assertTrue(unsupported.stream().anyMatch(node ->
                "end".equals(node.getNodeId())
                        && "TIMER".equals(node.getCategory()) == false
                        && "EVENT".equals(node.getCategory())
                        && node.getReason().contains("终止")));

        // 多实例审批节点同时进入并行结构清单。
        assertTrue(report.getParallelStructures().stream().anyMatch(item ->
                "multi".equals(item.getStructureId())
                        && "MULTI_INSTANCE".equals(item.getKind())
                        && "false".equals(String.valueOf(item.isSequential()))
                        && "${approvers}".equals(item.getCollection())));
        // 子流程内的审批节点也会被结构分析列出。
        assertEquals(1, report.getApprovalNodes().size());
        assertEquals("multi", report.getApprovalNodes().get(0).getNodeId());
    }

    @Test
    void topologyChecksRejectCyclesCrossContainerAndFreeFanoutAndKeepSimpleFlowExpressible()
            throws IOException {
        byte[] cycleZip = zip("cycle.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="cycle" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="taskA" name="节点 A" activiti:assignee="zhangsan"/>
                    <userTask id="taskB" name="节点 B" activiti:assignee="lisi"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="taskA"/>
                    <sequenceFlow id="f2" sourceRef="taskA" targetRef="taskB"/>
                    <sequenceFlow id="f3" sourceRef="taskB" targetRef="taskA"/>
                    <sequenceFlow id="f4" sourceRef="taskB" targetRef="end"/>
                  </process>
                </definitions>
                """);
        ProcessPackageReportVo cycleReport = BpmnPackageReportAnalyzer.analyze(cycleZip, "cycle", List.of());
        assertFalse(cycleReport.getSummary().isDesignerExpressible());
        assertTrue(cycleReport.getUnsupportedNodes().stream().anyMatch(node ->
                node.getReason().contains("环路/回边") && node.getNodeId().startsWith("task")),
                cycleReport.getUnsupportedNodes().toString());

        byte[] fanoutZip = zip("fanout.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="fanout" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="first" name="一审" activiti:assignee="zhangsan"/>
                    <userTask id="second" name="二审" activiti:assignee="lisi"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="first"/>
                    <sequenceFlow id="f2" sourceRef="first" targetRef="second"/>
                    <sequenceFlow id="f3" sourceRef="first" targetRef="end"/>
                    <sequenceFlow id="f4" sourceRef="second" targetRef="end"/>
                  </process>
                </definitions>
                """);
        ProcessPackageReportVo fanoutReport = BpmnPackageReportAnalyzer.analyze(fanoutZip, "fanout", List.of());
        assertFalse(fanoutReport.getSummary().isDesignerExpressible());
        assertTrue(fanoutReport.getUnsupportedNodes().stream().anyMatch(node ->
                "first".equals(node.getNodeId())
                        && node.getReason().contains("多路无条件分流")), fanoutReport.getUnsupportedNodes().toString());

        byte[] subprocessZip = zip("subflow.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="subflow" isExecutable="true">
                    <startEvent id="start"/>
                    <subProcess id="sub" name="子流程">
                      <startEvent id="subStart"/>
                      <userTask id="subTask" name="子任务" activiti:assignee="zhangsan"/>
                      <endEvent id="subEnd"/>
                      <sequenceFlow id="sf1" sourceRef="subStart" targetRef="subTask"/>
                      <sequenceFlow id="sf2" sourceRef="subTask" targetRef="subEnd"/>
                    </subProcess>
                    <userTask id="after" name="后续" activiti:assignee="lisi"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="sub"/>
                    <sequenceFlow id="f2" sourceRef="subTask" targetRef="after"/>
                    <sequenceFlow id="f3" sourceRef="after" targetRef="end"/>
                  </process>
                </definitions>
                """);
        ProcessPackageReportVo crossReport =
                BpmnPackageReportAnalyzer.analyze(subprocessZip, "subflow", List.of());
        assertTrue(crossReport.getUnsupportedNodes().stream().anyMatch(node ->
                "subTask".equals(node.getNodeId())
                        && node.getReason().contains("跨容器连线")), crossReport.getUnsupportedNodes().toString());
    }

    @Test
    void inclusiveAndComplexGatewayDetailIncludesOutgoingConditionExpressions() throws IOException {
        byte[] zip = zip("inclusive-detail.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="inclusiveDetail" isExecutable="true">
                    <startEvent id="start"/>
                    <inclusiveGateway id="anyGateway" name="包容分支"/>
                    <complexGateway id="complexGateway" name="复杂分支"/>
                    <userTask id="one" name="一审" activiti:assignee="zhangsan"/>
                    <userTask id="two" name="二审" activiti:assignee="lisi"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f0" sourceRef="start" targetRef="anyGateway"/>
                    <sequenceFlow id="f1" sourceRef="anyGateway" targetRef="one">
                      <conditionExpression xsi:type="tFormalExpression">${amount &gt; 100}</conditionExpression>
                    </sequenceFlow>
                    <sequenceFlow id="f2" sourceRef="anyGateway" targetRef="complexGateway">
                      <conditionExpression xsi:type="tFormalExpression">${amount &lt;= 100}</conditionExpression>
                    </sequenceFlow>
                    <sequenceFlow id="f3" sourceRef="complexGateway" targetRef="two"/>
                    <sequenceFlow id="f4" sourceRef="one" targetRef="end"/>
                    <sequenceFlow id="f5" sourceRef="two" targetRef="end"/>
                  </process>
                </definitions>
                """);
        ProcessPackageReportVo report =
                BpmnPackageReportAnalyzer.analyze(zip, "inclusiveDetail", List.of());
        PackageUnsupportedNodeVo inclusive = report.getUnsupportedNodes().stream()
                .filter(node -> "anyGateway".equals(node.getNodeId()))
                .findFirst().orElseThrow();
        assertNotNull(inclusive.getDetail());
        assertTrue(inclusive.getDetail().contains("${amount > 100}"), inclusive.getDetail());
        assertTrue(inclusive.getDetail().contains("${amount <= 100}"), inclusive.getDetail());
        // Flowable 解析器把 complexGateway 归为 ExclusiveGateway；复杂/包容网关 handler 均写明细，
        // 这里以包容网关出向表达式明细钉住格式。
        assertTrue(report.getUnsupportedNodes().stream()
                .anyMatch(node -> node.getDetail() != null && node.getDetail().contains("f2")));
    }

    @Test
    void plainUserTaskPackageIsDirectlyExpressibleByDesigner() throws IOException {
        byte[] zip = zip("plain.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="plain" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="only" name="唯一节点" activiti:assignee="zhangsan"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="only"/>
                    <sequenceFlow id="f2" sourceRef="only" targetRef="end"/>
                  </process>
                </definitions>
                """);

        ProcessPackageReportVo report = BpmnPackageReportAnalyzer.analyze(zip, "plain", List.of());

        assertTrue(report.getUnsupportedNodes().isEmpty());
        assertTrue(report.getConditionBranches().isEmpty());
        assertTrue(report.getParallelStructures().isEmpty());
        assertTrue(report.getSummary().isDesignerExpressible());
        assertEquals(1, report.getSummary().getApprovalNodeCount());
    }

    @Test
    void unparsableZipReturnsParseErrorInsteadOfThrowing() throws IOException {
        byte[] zip = zip("readme.txt", "不是流程图");

        ProcessPackageReportVo report = BpmnPackageReportAnalyzer.analyze(zip, "any", List.of());

        assertEquals("流程 zip 里没有可解析的流程图", report.getParseError());
        assertTrue(report.getApprovalNodes().isEmpty());
        assertTrue(report.getUnsupportedNodes().isEmpty());
        assertFalse(report.getSummary().isDesignerExpressible());
        assertTrue(report.getExecution().isExecutabilityUnaffected());
        assertTrue(report.getLimitations().stream().anyMatch(item ->
                "NO_AUTO_CONVERSION".equals(item.getCode())));
    }

    private static byte[] zip(String entryName, String content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry(entryName));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}
