package com.lautung.lingshu.oa.process.simulation;

import com.lautung.lingshu.oa.vo.process.SimulationApproverVo;
import com.lautung.lingshu.oa.vo.process.SimulationRunVo;
import com.lautung.lingshu.oa.vo.process.SimulationScenarioChangeVo;
import com.lautung.lingshu.oa.vo.process.SimulationScenarioDiffVo;
import com.lautung.lingshu.oa.vo.process.SimulationStepVo;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 模拟场景路径差异（#605）：纯函数比较基准结果与本次结果的节点序列、命中分支、预计审批人、
 * 审批方式、备用审批人启用与整体成败，输出可读变化说明。不读取组织或数据库，只比较调用方
 * 已经按当前操作者数据范围裁剪过的结果视图。
 */
public final class SimulationScenarioDiffer {

    public static final String TYPE_ADDED_NODE = "ADDED_NODE";
    public static final String TYPE_REMOVED_NODE = "REMOVED_NODE";
    public static final String TYPE_BRANCH_CHANGED = "BRANCH_CHANGED";
    public static final String TYPE_APPROVER_CHANGED = "APPROVER_CHANGED";
    public static final String TYPE_APPROVAL_MODE_CHANGED = "APPROVAL_MODE_CHANGED";
    public static final String TYPE_BACKUP_CHANGED = "BACKUP_CHANGED";
    public static final String TYPE_PARALLEL_PATH_CHANGED = "PARALLEL_PATH_CHANGED";
    public static final String TYPE_NODE_ERROR = "NODE_ERROR";
    public static final String TYPE_ORDER_CHANGED = "ORDER_CHANGED";
    public static final String TYPE_RESULT_CHANGED = "RESULT_CHANGED";

    private static final String NO_BASELINE_SUMMARY = "暂无历史结果可比对";
    private static final String NO_CHANGE_SUMMARY = "路径无变化";

    private SimulationScenarioDiffer() {
    }

    /** 比较基准结果与当前结果；基准缺失时返回无历史可比对（不视为变化）。 */
    public static SimulationScenarioDiffVo diff(SimulationRunVo baseline, SimulationRunVo current) {
        SimulationScenarioDiffVo diff = new SimulationScenarioDiffVo();
        List<SimulationScenarioChangeVo> changes = new ArrayList<>();
        if (baseline == null) {
            diff.setHasBaseline(false);
            diff.setChanged(false);
            diff.setSummary(NO_BASELINE_SUMMARY);
            diff.setChanges(changes);
            return diff;
        }
        List<SimulationStepVo> beforeSteps = steps(baseline);
        List<SimulationStepVo> afterSteps = steps(current);
        Map<String, SimulationStepVo> beforeByNode = index(beforeSteps);
        Map<String, SimulationStepVo> afterByNode = index(afterSteps);

        for (SimulationStepVo after : afterSteps) {
            SimulationStepVo before = beforeByNode.get(nodeKey(after));
            if (before == null) {
                changes.add(change(TYPE_ADDED_NODE, after.getNodeId(), label(after),
                        null, stepSummary(after),
                        "新增节点[" + label(after) + "]" + stepSuffix(after)));
                continue;
            }
            compareNode(before, after, changes);
        }
        for (SimulationStepVo before : beforeSteps) {
            if (afterByNode.containsKey(nodeKey(before))) {
                continue;
            }
            changes.add(change(TYPE_REMOVED_NODE, before.getNodeId(), label(before),
                    stepSummary(before), null,
                    "移除节点[" + label(before) + "]" + stepSuffix(before)));
        }
        compareOrder(beforeSteps, afterSteps, beforeByNode, afterByNode, changes);
        String beforeResult = resultText(baseline);
        String afterResult = resultText(current);
        if (!Objects.equals(beforeResult, afterResult)) {
            changes.add(change(TYPE_RESULT_CHANGED, null, null, beforeResult, afterResult,
                    "模拟结果由[" + beforeResult + "]变为[" + afterResult + "]"));
        }

        diff.setHasBaseline(true);
        diff.setChanged(!changes.isEmpty());
        diff.setSummary(changes.isEmpty()
                ? NO_CHANGE_SUMMARY
                : "路径发生变化（" + changes.size() + " 处）");
        diff.setChanges(changes);
        return diff;
    }

    private static void compareNode(SimulationStepVo before,
                                    SimulationStepVo after,
                                    List<SimulationScenarioChangeVo> changes) {
        String nodeId = after.getNodeId();
        String nodeName = label(after);
        if (isCondition(before) || isCondition(after)) {
            if (!Objects.equals(branchIdentity(before), branchIdentity(after))) {
                String beforeBranch = branchText(before);
                String afterBranch = branchText(after);
                changes.add(change(TYPE_BRANCH_CHANGED, nodeId, nodeName, beforeBranch, afterBranch,
                        "节点[" + nodeName + "]命中分支由[" + beforeBranch + "]变为[" + afterBranch + "]"));
            }
        }
        if (isApproval(before) || isApproval(after)) {
            // 评审 OCR2 S8：基准若由受限保存者脱敏落库（存在 visible=false 的审批人），当前宽范围
            // 操作者重跑看到的真实姓名不是路径变化；抑制该节点的审批人差异，避免虚假 APPROVER_CHANGED。
            if (!hasRedactedApprover(before)) {
                String beforeApprovers = approverText(before);
                String afterApprovers = approverText(after);
                if (!Objects.equals(beforeApprovers, afterApprovers)) {
                    changes.add(change(TYPE_APPROVER_CHANGED, nodeId, nodeName,
                            beforeApprovers, afterApprovers,
                            "节点[" + nodeName + "]预计审批人由[" + beforeApprovers
                                    + "]变为[" + afterApprovers + "]"));
                }
            }
            String beforeMode = approvalModeText(before);
            String afterMode = approvalModeText(after);
            if (!Objects.equals(beforeMode, afterMode)) {
                changes.add(change(TYPE_APPROVAL_MODE_CHANGED, nodeId, nodeName,
                        beforeMode, afterMode,
                        "节点[" + nodeName + "]审批方式由[" + beforeMode + "]变为[" + afterMode + "]"));
            }
            String beforeBackup = backupText(before);
            String afterBackup = backupText(after);
            if (!Objects.equals(beforeBackup, afterBackup)) {
                changes.add(change(TYPE_BACKUP_CHANGED, nodeId, nodeName,
                        beforeBackup, afterBackup,
                        "节点[" + nodeName + "]备用审批人由[" + beforeBackup
                                + "]变为[" + afterBackup + "]"));
            }
        }
        if (!Objects.equals(parallelPathIdentity(before), parallelPathIdentity(after))) {
            String beforePath = parallelPathText(before);
            String afterPath = parallelPathText(after);
            changes.add(change(TYPE_PARALLEL_PATH_CHANGED, nodeId, nodeName,
                    beforePath, afterPath,
                    "节点[" + nodeName + "]并行路径由[" + beforePath + "]变为[" + afterPath + "]"));
        }
        String beforeError = textOf(before == null ? null : before.getError());
        String afterError = textOf(after == null ? null : after.getError());
        if (!Objects.equals(beforeError, afterError)) {
            changes.add(change(TYPE_NODE_ERROR, nodeId, nodeName, beforeError, afterError,
                    "节点[" + nodeName + "]错误由[" + errorText(beforeError)
                            + "]变为[" + errorText(afterError) + "]"));
        }
    }

    private static void compareOrder(List<SimulationStepVo> beforeSteps,
                                     List<SimulationStepVo> afterSteps,
                                     Map<String, SimulationStepVo> beforeByNode,
                                     Map<String, SimulationStepVo> afterByNode,
                                     List<SimulationScenarioChangeVo> changes) {
        List<String> beforeOrder = new ArrayList<>();
        List<String> afterOrder = new ArrayList<>();
        Set<String> common = new LinkedHashSet<>();
        for (SimulationStepVo step : beforeSteps) {
            if (afterByNode.containsKey(nodeKey(step))) {
                common.add(nodeKey(step));
            }
        }
        for (SimulationStepVo step : beforeSteps) {
            if (common.contains(nodeKey(step))) {
                beforeOrder.add(nodeKey(step));
            }
        }
        for (SimulationStepVo step : afterSteps) {
            if (common.contains(nodeKey(step))) {
                afterOrder.add(nodeKey(step));
            }
        }
        if (beforeOrder.equals(afterOrder)) {
            return;
        }
        List<String> beforeNames = new ArrayList<>();
        for (String key : beforeOrder) {
            beforeNames.add(label(beforeByNode.get(key)));
        }
        List<String> afterNames = new ArrayList<>();
        for (String key : afterOrder) {
            afterNames.add(label(afterByNode.get(key)));
        }
        String beforeText = String.join(" → ", beforeNames);
        String afterText = String.join(" → ", afterNames);
        changes.add(change(TYPE_ORDER_CHANGED, null, null, beforeText, afterText,
                "路径节点顺序由[" + beforeText + "]变为[" + afterText + "]"));
    }

    private static List<SimulationStepVo> steps(SimulationRunVo run) {
        if (run == null || run.getSteps() == null) {
            return List.of();
        }
        List<SimulationStepVo> result = new ArrayList<>();
        for (SimulationStepVo step : run.getSteps()) {
            if (step != null) {
                result.add(step);
            }
        }
        return result;
    }

    private static Map<String, SimulationStepVo> index(List<SimulationStepVo> steps) {
        Map<String, SimulationStepVo> map = new LinkedHashMap<>();
        for (SimulationStepVo step : steps) {
            map.putIfAbsent(nodeKey(step), step);
        }
        return map;
    }

    private static String nodeKey(SimulationStepVo step) {
        if (step == null) {
            return "";
        }
        return StringUtils.hasText(step.getNodeId()) ? step.getNodeId() : "";
    }

    private static String label(SimulationStepVo step) {
        if (step == null) {
            return "";
        }
        return StringUtils.hasText(step.getNodeName()) ? step.getNodeName() : textOf(step.getNodeId());
    }

    private static boolean isCondition(SimulationStepVo step) {
        return step != null && "CONDITION".equals(step.getNodeType());
    }

    private static boolean isApproval(SimulationStepVo step) {
        return step != null && "APPROVAL".equals(step.getNodeType());
    }

    private static String branchText(SimulationStepVo step) {
        if (step == null) {
            return "（无）";
        }
        boolean isDefault = Boolean.TRUE.equals(step.getDefaultBranchSelected());
        String name = StringUtils.hasText(step.getSelectedBranchName())
                ? step.getSelectedBranchName() : textOf(step.getSelectedBranchId());
        if (isDefault) {
            return StringUtils.hasText(name) && !"默认分支".equals(name)
                    ? "默认分支（" + name + "）" : "默认分支";
        }
        return StringUtils.hasText(name) ? name : "（未选择）";
    }

    private static String approverText(SimulationStepVo step) {
        if (step == null || step.getApprovers() == null || step.getApprovers().isEmpty()) {
            return "（无）";
        }
        List<String> names = new ArrayList<>();
        for (SimulationApproverVo approver : step.getApprovers()) {
            if (approver == null) {
                continue;
            }
            if (!approver.isVisible()) {
                names.add("无权限查看");
            } else if (StringUtils.hasText(approver.getName())) {
                names.add(approver.getName());
            } else if (StringUtils.hasText(approver.getUsername())) {
                names.add(approver.getUsername());
            } else if (approver.getId() != null) {
                names.add("#" + approver.getId());
            } else {
                names.add("未知");
            }
        }
        return names.isEmpty() ? "（无）" : String.join("、", names);
    }

    private static boolean hasRedactedApprover(SimulationStepVo step) {
        if (step == null || step.getApprovers() == null) {
            return false;
        }
        for (SimulationApproverVo approver : step.getApprovers()) {
            if (approver != null && !approver.isVisible()) {
                return true;
            }
        }
        return false;
    }

    private static String approvalModeText(SimulationStepVo step) {
        if (step == null) {
            return "";
        }
        if ("COUNTERSIGN".equals(step.getApprovalMode())) {
            return "会签";
        }
        if (Boolean.TRUE.equals(step.getCandidate())) {
            return "或签";
        }
        return "单人审批";
    }

    private static String backupText(SimulationStepVo step) {
        if (step == null || !Boolean.TRUE.equals(step.getBackupApproverUsed())) {
            return "未启用";
        }
        String reason = textOf(step.getBackupReason());
        return reason.isEmpty() ? "已启用" : "启用（" + reason + "）";
    }

    /**
     * 分支判等用稳定 ID（评审 5107757289）：默认标记 + 命中分支 id；仅展示文案使用分支名称，
     * 避免改名误报、同名分支互切漏报。缺 id 的历史结果退回文案判等。
     */
    private static String branchIdentity(SimulationStepVo step) {
        if (step == null) {
            return "";
        }
        String branchId = textOf(step.getSelectedBranchId());
        if (branchId.isEmpty()) {
            return "text:" + branchText(step);
        }
        return (Boolean.TRUE.equals(step.getDefaultBranchSelected()) ? "default:" : "branch:") + branchId;
    }

    /** 并行路径归属判等用稳定 ID（并行节点 id + 路径 id）；缺 id 的历史结果退回文案判等。 */
    private static String parallelPathIdentity(SimulationStepVo step) {
        if (step == null) {
            return "";
        }
        String nodeId = textOf(step.getParallelNodeId());
        String pathId = textOf(step.getParallelPathId());
        if (nodeId.isEmpty() && pathId.isEmpty()) {
            return "text:" + parallelPathText(step);
        }
        return nodeId + "|" + pathId;
    }

    private static String parallelPathText(SimulationStepVo step) {
        if (step == null) {
            return "（无）";
        }
        String parallel = StringUtils.hasText(step.getParallelNodeName())
                ? step.getParallelNodeName()
                : textOf(step.getParallelNodeId());
        String path = StringUtils.hasText(step.getParallelPathName())
                ? step.getParallelPathName()
                : textOf(step.getParallelPathId());
        if (parallel.isEmpty() && path.isEmpty()) {
            return "（无）";
        }
        if (path.isEmpty()) {
            return parallel;
        }
        return parallel.isEmpty() ? path : parallel + " / " + path;
    }

    private static String stepSummary(SimulationStepVo step) {
        if (step == null) {
            return "";
        }
        if (isCondition(step)) {
            return "条件分支：" + branchText(step);
        }
        if (isApproval(step)) {
            return "审批人：" + approverText(step) + "（" + approvalModeText(step) + "）";
        }
        if ("PARALLEL".equals(step.getNodeType())) {
            return "并行节点";
        }
        return textOf(step.getNodeType());
    }

    private static String stepSuffix(SimulationStepVo step) {
        if (isCondition(step)) {
            return "（分支：" + branchText(step) + "）";
        }
        if (isApproval(step)) {
            return "（审批人：" + approverText(step) + "）";
        }
        return "";
    }

    private static String resultText(SimulationRunVo run) {
        if (run == null) {
            return "未知";
        }
        String status = run.isSuccess() ? "成功" : "失败";
        String error = textOf(run.getError());
        return error.isEmpty() ? status : status + "：" + error;
    }

    private static String errorText(String error) {
        return StringUtils.hasText(error) ? error : "（无）";
    }

    private static String textOf(String value) {
        return value == null ? "" : value;
    }

    private static SimulationScenarioChangeVo change(String type, String nodeId, String nodeName,
                                                     String before, String after, String message) {
        SimulationScenarioChangeVo vo = new SimulationScenarioChangeVo();
        vo.setType(type);
        vo.setNodeId(nodeId);
        vo.setNodeName(nodeName);
        vo.setBefore(before);
        vo.setAfter(after);
        vo.setMessage(message);
        return vo;
    }
}
