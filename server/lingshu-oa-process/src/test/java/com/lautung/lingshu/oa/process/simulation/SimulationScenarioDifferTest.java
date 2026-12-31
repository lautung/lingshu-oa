package com.lautung.lingshu.oa.process.simulation;

import com.lautung.lingshu.oa.vo.process.SimulationApproverVo;
import com.lautung.lingshu.oa.vo.process.SimulationRunVo;
import com.lautung.lingshu.oa.vo.process.SimulationScenarioChangeVo;
import com.lautung.lingshu.oa.vo.process.SimulationScenarioDiffVo;
import com.lautung.lingshu.oa.vo.process.SimulationStepVo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 评审 5107757289：分支/并行路径判等用稳定 ID，名称只做展示。 */
class SimulationScenarioDifferTest {

    @Test
    void branchRenameWithSameIdIsNotReportedAsChanged() {
        SimulationStepVo before = conditionStep("branch_1", "旧分支名", false);
        SimulationStepVo after = conditionStep("branch_1", "新分支名", false);

        SimulationScenarioDiffVo diff = SimulationScenarioDiffer.diff(run(before), run(after));

        assertFalse(diff.isChanged(), diff.toString());
        assertEquals("路径无变化", diff.getSummary());
        assertTrue(diff.getChanges().isEmpty());
    }

    @Test
    void switchingBetweenSameNameDifferentBranchIdsIsReportedAsBranchChanged() {
        SimulationStepVo before = conditionStep("branch_a", "同名分支", false);
        SimulationStepVo after = conditionStep("branch_b", "同名分支", false);

        SimulationScenarioDiffVo diff = SimulationScenarioDiffer.diff(run(before), run(after));

        assertTrue(diff.isChanged());
        SimulationScenarioChangeVo change = diff.getChanges().stream()
                .filter(item -> SimulationScenarioDiffer.TYPE_BRANCH_CHANGED.equals(item.getType()))
                .findFirst().orElseThrow();
        assertEquals("同名分支", change.getBefore());
        assertEquals("同名分支", change.getAfter());
    }

    @Test
    void parallelPathRenameWithSameIdsIsNotReportedButIdSwitchWithSameNamesIs() {
        SimulationStepVo renamedBefore = parallelStep("path_1", "旧路径名");
        SimulationStepVo renamedAfter = parallelStep("path_1", "新路径名");
        assertFalse(SimulationScenarioDiffer.diff(run(renamedBefore), run(renamedAfter)).isChanged());

        SimulationStepVo pathA = parallelStep("path_a", "同名路径");
        SimulationStepVo pathB = parallelStep("path_b", "同名路径");
        SimulationScenarioDiffVo diff = SimulationScenarioDiffer.diff(run(pathA), run(pathB));
        assertTrue(diff.getChanges().stream()
                .anyMatch(item -> SimulationScenarioDiffer.TYPE_PARALLEL_PATH_CHANGED.equals(item.getType())));
    }

    @Test
    void redactedBaselineSuppressesFalseApproverChanged() {
        SimulationStepVo before = approvalStep(redactedApprover());
        SimulationStepVo after = approvalStep(visibleApprover("t605审批人乙", "t605-approver-b"));

        SimulationScenarioDiffVo diff = SimulationScenarioDiffer.diff(run(before), run(after));

        assertFalse(diff.isChanged(), diff.toString());
        assertTrue(diff.getChanges().stream()
                .noneMatch(item -> SimulationScenarioDiffer.TYPE_APPROVER_CHANGED.equals(item.getType())));
    }

    @Test
    void visibleApproverChangeIsStillReported() {
        SimulationStepVo before = approvalStep(visibleApprover("张三", "zhangsan"));
        SimulationStepVo after = approvalStep(visibleApprover("李四", "lisi"));

        SimulationScenarioDiffVo diff = SimulationScenarioDiffer.diff(run(before), run(after));

        assertTrue(diff.isChanged());
        assertTrue(diff.getChanges().stream()
                .anyMatch(item -> SimulationScenarioDiffer.TYPE_APPROVER_CHANGED.equals(item.getType())));
    }

    private static SimulationStepVo conditionStep(String branchId, String branchName, boolean defaultBranch) {
        SimulationStepVo step = new SimulationStepVo();
        step.setNodeId("cond_1");
        step.setNodeType("CONDITION");
        step.setNodeName("条件分流");
        step.setSelectedBranchId(branchId);
        step.setSelectedBranchName(branchName);
        step.setDefaultBranchSelected(defaultBranch);
        return step;
    }

    private static SimulationStepVo parallelStep(String pathId, String pathName) {
        SimulationStepVo step = new SimulationStepVo();
        step.setNodeId("node_1");
        step.setNodeType("APPROVAL");
        step.setNodeName("审批");
        step.setParallelNodeId("par_1");
        step.setParallelNodeName("并行");
        step.setParallelPathId(pathId);
        step.setParallelPathName(pathName);
        return step;
    }

    private static SimulationStepVo approvalStep(SimulationApproverVo approver) {
        SimulationStepVo step = new SimulationStepVo();
        step.setNodeId("node_1");
        step.setNodeType("APPROVAL");
        step.setNodeName("财务审批");
        step.setApprovers(List.of(approver));
        return step;
    }

    private static SimulationApproverVo visibleApprover(String name, String username) {
        SimulationApproverVo approver = new SimulationApproverVo();
        approver.setVisible(true);
        approver.setName(name);
        approver.setUsername(username);
        return approver;
    }

    private static SimulationApproverVo redactedApprover() {
        SimulationApproverVo approver = new SimulationApproverVo();
        approver.setVisible(false);
        return approver;
    }

    private static SimulationRunVo run(SimulationStepVo... steps) {
        SimulationRunVo run = new SimulationRunVo();
        run.setSuccess(true);
        run.setSteps(List.of(steps));
        return run;
    }
}
