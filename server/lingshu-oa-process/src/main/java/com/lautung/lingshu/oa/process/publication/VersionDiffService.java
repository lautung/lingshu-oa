package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.model.process.ProcessApproverRule;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.approval.ApprovalMode;
import com.lautung.lingshu.oa.process.approval.ApproverSourceType;
import com.lautung.lingshu.oa.process.approval.SelfApprovalMode;
import com.lautung.lingshu.oa.process.design.DesignText;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionOperator;
import com.lautung.lingshu.oa.process.design.condition.FormFieldExtractor;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import com.lautung.lingshu.oa.process.service.OaProcessApproverRuleService;
import com.lautung.lingshu.oa.vo.process.VersionDiffItemVo;
import com.lautung.lingshu.oa.vo.process.VersionDiffVo;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 审批模板版本差异报告（#583，ADR 0093/0095）：比较当前生效版本（发布前基线）与待发布版本，
 * 输出业务语义差异——节点增删改名与顺序、条件阈值/组合/分支优先级、审批人来源与目标、
 * 自审策略、表单字段与必填性变化以及流程来源。发布检查与发布校验共用本服务，首次发布
 * （无基线）以新增摘要呈现。
 */
@Service
public class VersionDiffService {

    private static final String CATEGORY_NODE = "NODE";
    private static final String CATEGORY_PARALLEL = "PARALLEL";
    private static final String CATEGORY_CONDITION = "CONDITION";
    private static final String CATEGORY_APPROVER = "APPROVER";
    private static final String CATEGORY_APPROVAL_MODE = "APPROVAL_MODE";
    private static final String CATEGORY_TIME_LIMIT = "TIME_LIMIT";
    private static final String CATEGORY_SELF_APPROVAL = "SELF_APPROVAL";
    private static final String CATEGORY_BACKUP_APPROVER = "BACKUP_APPROVER";
    private static final String CATEGORY_FORM = "FORM";
    private static final String CATEGORY_SOURCE = "SOURCE";

    private static final String CHANGE_ADDED = "ADDED";
    private static final String CHANGE_REMOVED = "REMOVED";
    private static final String CHANGE_RENAMED = "RENAMED";
    private static final String CHANGE_CHANGED = "CHANGED";
    private static final String CHANGE_REORDERED = "REORDERED";

    private final OaProcessTemplateRepository templateRepository;
    private final OaProcessApproverRuleService approverRuleService;
    private final ProcessOrgReadRepository orgReadRepository;
    private final ProcessDefinitionStorage processDefinitionStorage;

    public VersionDiffService(
            OaProcessTemplateRepository templateRepository,
            OaProcessApproverRuleService approverRuleService,
            ProcessOrgReadRepository orgReadRepository,
            ProcessDefinitionStorage processDefinitionStorage) {
        this.templateRepository = templateRepository;
        this.approverRuleService = approverRuleService;
        this.orgReadRepository = orgReadRepository;
        this.processDefinitionStorage = processDefinitionStorage;
    }

    /**
     * 按模板层当前生效版本作为基线计算待发布版本的差异；当前无生效版本时为首次发布。
     */
    public VersionDiffVo diff(ProcessTemplate candidate, ProcessTemplateDef def,
                              List<ConditionFieldDefinition> catalog) {
        if (candidate == null) {
            throw new IllegalArgumentException("待发布版本不能为空");
        }
        ProcessTemplate baseline = null;
        if (def != null && def.getCurrentVersionId() != null
                && !Objects.equals(def.getCurrentVersionId(), candidate.getId())) {
            baseline = templateRepository.getById(def.getCurrentVersionId());
        }
        return diff(baseline, candidate, catalog);
    }

    /** 比较给定基线与待发布版本（基线为 null 表示首次发布）。 */
    public VersionDiffVo diff(ProcessTemplate baseline, ProcessTemplate candidate,
                              List<ConditionFieldDefinition> catalog) {
        if (candidate == null) {
            throw new IllegalArgumentException("待发布版本不能为空");
        }
        Snapshot candidateSnapshot = snapshotOf(candidate, catalog);
        VersionDiffVo vo = new VersionDiffVo();
        vo.setTemplateId(candidate.getTemplateId());
        vo.setCandidateVersionId(candidate.getId());
        vo.setCandidateVersionNo(candidate.getVersionNo());
        if (baseline == null) {
            vo.setFirstPublish(true);
            vo.setHasChanges(true);
            buildFirstPublishDiff(candidateSnapshot, vo);
            return vo;
        }
        Snapshot baselineSnapshot = snapshotOf(baseline, catalog);
        vo.setBaselineVersionId(baseline.getId());
        vo.setBaselineVersionNo(baseline.getVersionNo());
        vo.setFirstPublish(false);
        Context context = new Context(baselineSnapshot, candidateSnapshot, catalog);
        compareSource(baselineSnapshot, candidateSnapshot, vo);
        compareNodes(context, vo);
        compareParallelPaths(context, vo);
        compareConditions(context, vo);
        compareApprovers(context, vo);
        compareApprovalModes(context, vo);
        compareTimeLimits(context, vo);
        compareBackupApprovers(context, vo);
        compareSelfApproval(context, vo);
        compareFormFields(baselineSnapshot, candidateSnapshot, vo);
        vo.setHasChanges(!vo.getItems().isEmpty());
        vo.setSummary(changeSummary(vo, baseline.getVersionNo()));
        return vo;
    }

    // ------------------------------------------------------------------
    // 首次发布（无基线）新增摘要
    // ------------------------------------------------------------------

    private void buildFirstPublishDiff(Snapshot candidate, VersionDiffVo vo) {
        Context context = new Context(candidate, candidate, null);
        int approvals = 0;
        int parallels = 0;
        int conditions = 0;
        int branches = 0;
        for (NodeView node : candidate.nodes.values()) {
            if (node.condition()) {
                conditions++;
                ConditionNodeView condition = node.conditionView();
                if (condition != null) {
                    branches += condition.branches().size();
                }
                addItem(vo, CATEGORY_NODE, CHANGE_ADDED,
                        "新增条件分支节点[" + DesignText.label(node.name(), node.id()) + "]"
                                + conditionNodeSuffix(node.conditionView()),
                        node.id(), null, null, node.name());
            } else if (node.parallel()) {
                parallels++;
                addItem(vo, CATEGORY_PARALLEL, CHANGE_ADDED,
                        "新增并行节点[" + DesignText.label(node.name(), node.id()) + "]"
                                + parallelNodeSuffix(node.parallelView()),
                        node.id(), null, null, node.name());
            } else {
                approvals++;
                addItem(vo, CATEGORY_NODE, CHANGE_ADDED,
                        "新增审批节点[" + DesignText.label(node.name(), node.id()) + "]"
                                + approvalNodeSuffix(node, context),
                        node.id(), null, null, node.name());
            }
        }
        for (FieldInfo field : candidate.fields.values()) {
            addItem(vo, CATEGORY_FORM, CHANGE_ADDED,
                    "新增表单字段[" + fieldDisplay(field) + "]（" + (field.required() ? "必填" : "选填") + "）",
                    null, null, null, field.title());
        }
        List<String> parts = new ArrayList<>();
        if (approvals > 0) {
            parts.add("新增 " + approvals + " 个审批节点");
        }
        if (parallels > 0) {
            parts.add("新增 " + parallels + " 个并行节点");
        }
        if (conditions > 0) {
            parts.add("新增 " + conditions + " 个条件分支节点");
        }
        if (branches > 0) {
            parts.add("新增 " + branches + " 条条件分支");
        }
        if (!candidate.fields.isEmpty()) {
            parts.add("新增 " + candidate.fields.size() + " 个表单字段");
        }
        if (parts.isEmpty()) {
            vo.setSummary("首次发布：暂无可展示的业务内容");
        } else {
            vo.setSummary("首次发布：" + String.join("、", parts));
        }
    }

    // ------------------------------------------------------------------
    // 流程来源
    // ------------------------------------------------------------------

    private void compareSource(Snapshot baseline, Snapshot candidate, VersionDiffVo vo) {
        if (!Objects.equals(baseline.source, candidate.source)) {
            String before = sourceLabel(baseline.source);
            String after = sourceLabel(candidate.source);
            addItem(vo, CATEGORY_SOURCE, CHANGE_CHANGED,
                    "流程来源从「" + before + "」改为「" + after + "」",
                    null, null, before, after);
            return;
        }
        if (ApprovalTemplateSupport.来源_上传.equals(baseline.source)) {
            if (!Objects.equals(baseline.processDefinitionKey, candidate.processDefinitionKey)) {
                addItem(vo, CATEGORY_SOURCE, CHANGE_CHANGED,
                        "流程定义 key 从「" + nullToDash(baseline.processDefinitionKey)
                                + "」改为「" + nullToDash(candidate.processDefinitionKey) + "」",
                        null, null, baseline.processDefinitionKey, candidate.processDefinitionKey);
            } else if (!Objects.equals(baseline.processDefinitionPath, candidate.processDefinitionPath)) {
                addItem(vo, CATEGORY_SOURCE, CHANGE_CHANGED,
                        "上传流程 zip 已更换（流程定义 key：" + nullToDash(candidate.processDefinitionKey) + "）",
                        null, null, baseline.processDefinitionPath, candidate.processDefinitionPath);
            }
        }
    }

    // ------------------------------------------------------------------
    // 节点：新增 / 删除 / 改名 / 顺序
    // ------------------------------------------------------------------

    private void compareNodes(Context context, VersionDiffVo vo) {
        Snapshot baseline = context.baseline;
        Snapshot candidate = context.candidate;
        for (NodeView node : candidate.nodes.values()) {
            NodeView before = baseline.nodes.get(node.id());
            if (before == null) {
                String message;
                String category;
                if (node.condition()) {
                    category = CATEGORY_NODE;
                    message = "新增条件分支节点[" + DesignText.label(node.name(), node.id()) + "]"
                            + conditionNodeSuffix(node.conditionView());
                } else if (node.parallel()) {
                    category = CATEGORY_PARALLEL;
                    message = "新增并行节点[" + DesignText.label(node.name(), node.id()) + "]"
                            + parallelNodeSuffix(node.parallelView());
                } else {
                    category = CATEGORY_NODE;
                    message = "新增审批节点[" + DesignText.label(node.name(), node.id()) + "]"
                            + approvalNodeSuffix(node, context);
                }
                addItem(vo, category, CHANGE_ADDED, message,
                        node.id(), null, null, node.name());
                continue;
            }
            if (before.location() != null && node.location() != null
                    && !before.location().key().equals(node.location().key())) {
                String from = before.location().label();
                String to = node.location().label();
                addItem(vo, node.parallel() ? CATEGORY_PARALLEL : CATEGORY_NODE, CHANGE_CHANGED,
                        nodeKindLabel(node) + "[" + DesignText.label(node.name(), node.id())
                                + "]路径变化：从「" + from + "」调整为「" + to + "」",
                        node.id(), null, from, to);
            }
            if (!Objects.equals(before.name(), node.name())) {
                addItem(vo, node.parallel() ? CATEGORY_PARALLEL : CATEGORY_NODE, CHANGE_RENAMED,
                        nodeKindLabel(node) + "改名：[" + DesignText.label(before.name(), before.id())
                                + "] 改为 [" + DesignText.label(node.name(), node.id()) + "]",
                        node.id(), null, before.name(), node.name());
            }
        }
        for (NodeView node : baseline.nodes.values()) {
            if (!candidate.nodes.containsKey(node.id())) {
                addItem(vo, node.parallel() ? CATEGORY_PARALLEL : CATEGORY_NODE, CHANGE_REMOVED,
                        "删除" + nodeKindLabel(node) + "[" + DesignText.label(node.name(), node.id()) + "]",
                        node.id(), null, node.name(), null);
            }
        }
        compareApprovalOrder(baseline, candidate, vo);
    }

    private static String nodeKindLabel(NodeView node) {
        if (node.condition()) {
            return "条件分支节点";
        }
        if (node.parallel()) {
            return "并行节点";
        }
        return "审批节点";
    }

    // ------------------------------------------------------------------
    // 并行结构：节点在路径间的移动、路径增删改名与顺序
    // ------------------------------------------------------------------

    private void compareParallelPaths(Context context, VersionDiffVo vo) {
        for (NodeView node : context.candidate.nodes.values()) {
            if (!node.parallel() || node.parallelView() == null) {
                continue;
            }
            NodeView before = context.baseline.nodes.get(node.id());
            if (before == null || !before.parallel() || before.parallelView() == null) {
                continue;
            }
            compareParallelPathList(before.parallelView(), node.parallelView(), vo);
        }
    }

    private void compareParallelPathList(ParallelView before, ParallelView after, VersionDiffVo vo) {
        String parallelName = DesignText.label(after.name(), after.id());
        Map<String, ParallelPathView> beforePaths = new LinkedHashMap<>();
        for (ParallelPathView path : before.paths()) {
            beforePaths.put(path.id(), path);
        }
        Map<String, ParallelPathView> afterPaths = new LinkedHashMap<>();
        for (ParallelPathView path : after.paths()) {
            afterPaths.put(path.id(), path);
        }
        compareParallelPathOrder(before, after, beforePaths, afterPaths, parallelName, vo);
        for (ParallelPathView path : after.paths()) {
            ParallelPathView oldPath = beforePaths.get(path.id());
            String pathName = DesignText.label(path.name(), path.id());
            if (oldPath == null) {
                addItem(vo, CATEGORY_PARALLEL, CHANGE_ADDED,
                        "新增并行路径：并行节点[" + parallelName + "]的路径[" + pathName
                                + "]（路径内节点：" + parallelPathNodesText(path.nodes()) + "）",
                        after.id(), path.id(), null, pathName);
                continue;
            }
            if (!Objects.equals(oldPath.name(), path.name())) {
                addItem(vo, CATEGORY_PARALLEL, CHANGE_RENAMED,
                        "并行路径改名：并行节点[" + parallelName + "]的["
                                + DesignText.label(oldPath.name(), oldPath.id()) + "]改为["
                                + pathName + "]",
                        after.id(), path.id(), oldPath.name(), path.name());
            }
        }
        for (ParallelPathView path : before.paths()) {
            if (!afterPaths.containsKey(path.id())) {
                addItem(vo, CATEGORY_PARALLEL, CHANGE_REMOVED,
                        "删除并行路径：并行节点[" + parallelName + "]的路径["
                                + DesignText.label(path.name(), path.id()) + "]",
                        after.id(), path.id(), path.name(), null);
            }
        }
    }

    private void compareParallelPathOrder(ParallelView before, ParallelView after,
                                          Map<String, ParallelPathView> beforePaths,
                                          Map<String, ParallelPathView> afterPaths,
                                          String parallelName, VersionDiffVo vo) {
        List<String> beforeOrder = before.paths().stream()
                .map(ParallelPathView::id)
                .filter(afterPaths::containsKey)
                .toList();
        List<String> afterOrder = after.paths().stream()
                .map(ParallelPathView::id)
                .filter(beforePaths::containsKey)
                .toList();
        if (beforeOrder.size() < 2 || beforeOrder.equals(afterOrder)) {
            return;
        }
        String beforeText = parallelPathNames(before.paths(), beforeOrder);
        String afterText = parallelPathNames(after.paths(), afterOrder);
        addItem(vo, CATEGORY_PARALLEL, CHANGE_REORDERED,
                "并行路径顺序变化：并行节点[" + parallelName + "]的路径顺序从「" + beforeText
                        + "」调整为「" + afterText + "」",
                after.id(), null, beforeText, afterText);
    }

    private static String parallelPathNames(List<ParallelPathView> paths, List<String> ids) {
        List<String> names = new ArrayList<>();
        for (String id : ids) {
            ParallelPathView path = paths.stream()
                    .filter(item -> item.id().equals(id))
                    .findFirst()
                    .orElse(null);
            names.add(DesignText.label(path == null ? null : path.name(), id));
        }
        return String.join(" → ", names);
    }

    private static String parallelPathNodesText(List<ProcessDesignDefinition.DesignNode> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return "无";
        }
        List<String> names = new ArrayList<>();
        for (ProcessDesignDefinition.DesignNode node : nodes) {
            if (node != null) {
                names.add(DesignText.label(node.name(), node.id()));
            }
        }
        return names.isEmpty() ? "无" : String.join("、", names);
    }

    private void compareApprovalOrder(Snapshot baseline, Snapshot candidate, VersionDiffVo vo) {
        List<String> before = baseline.approvalOrder.stream()
                .filter(candidate.approvalOrder::contains)
                .toList();
        List<String> after = candidate.approvalOrder.stream()
                .filter(baseline.approvalOrder::contains)
                .toList();
        if (before.size() < 2 || before.equals(after)) {
            return;
        }
        String beforeText = joinNodeNames(baseline, before);
        String afterText = joinNodeNames(candidate, after);
        addItem(vo, CATEGORY_NODE, CHANGE_REORDERED,
                "审批节点顺序变化：从「" + beforeText + "」调整为「" + afterText + "」",
                null, null, beforeText, afterText);
    }

    private static String joinNodeNames(Snapshot snapshot, List<String> ids) {
        List<String> names = new ArrayList<>();
        for (String id : ids) {
            NodeView node = snapshot.nodes.get(id);
            names.add(DesignText.label(node == null ? null : node.name(), id));
        }
        return String.join(" → ", names);
    }

    // ------------------------------------------------------------------
    // 条件：分支优先级、分支增删改名、条件阈值/组合变化
    // ------------------------------------------------------------------

    private void compareConditions(Context context, VersionDiffVo vo) {
        Snapshot baseline = context.baseline;
        Snapshot candidate = context.candidate;
        for (NodeView node : candidate.nodes.values()) {
            if (!node.condition() || node.conditionView() == null) {
                continue;
            }
            NodeView beforeNode = baseline.nodes.get(node.id());
            if (beforeNode == null || !beforeNode.condition()
                    || beforeNode.conditionView() == null) {
                continue;
            }
            compareConditionNode(beforeNode.conditionView(), node.conditionView(), context, vo);
        }
    }

    private void compareConditionNode(ConditionNodeView before, ConditionNodeView after,
                                      Context context, VersionDiffVo vo) {
        String nodeName = DesignText.label(after.name(), after.id());
        Map<String, BranchView> beforeBranches = new LinkedHashMap<>();
        for (BranchView branch : before.branches()) {
            beforeBranches.put(branch.id(), branch);
        }
        Map<String, BranchView> afterBranches = new LinkedHashMap<>();
        for (BranchView branch : after.branches()) {
            afterBranches.put(branch.id(), branch);
        }
        compareBranchOrder(before, after, beforeBranches, afterBranches, nodeName, vo);

        for (BranchView branch : after.branches()) {
            BranchView oldBranch = beforeBranches.get(branch.id());
            String branchName = DesignText.label(branch.name(), branch.id());
            if (oldBranch == null) {
                addItem(vo, CATEGORY_CONDITION, CHANGE_ADDED,
                        "新增条件分支：条件分支节点[" + nodeName + "]的分支[" + branchName
                                + "]（条件：" + branchConditionsText(branch, context) + "）",
                        after.id(), branch.id(), null, branchName);
                continue;
            }
            if (!Objects.equals(oldBranch.name(), branch.name())) {
                addItem(vo, CATEGORY_CONDITION, CHANGE_RENAMED,
                        "条件分支改名：条件分支节点[" + nodeName + "]的[" + DesignText.label(oldBranch.name(), oldBranch.id())
                                + "]改为[" + branchName + "]",
                        after.id(), branch.id(), oldBranch.name(), branch.name());
            }
            compareBranchGroups(before, after, oldBranch, branch, context, vo);
        }
        for (BranchView branch : before.branches()) {
            if (!afterBranches.containsKey(branch.id())) {
                addItem(vo, CATEGORY_CONDITION, CHANGE_REMOVED,
                        "删除条件分支：条件分支节点[" + nodeName + "]的分支["
                                + DesignText.label(branch.name(), branch.id()) + "]",
                        after.id(), branch.id(), branch.name(), null);
            }
        }
        compareDefaultBranch(before, after, nodeName, vo);
    }

    private void compareBranchOrder(ConditionNodeView before, ConditionNodeView after,
                                    Map<String, BranchView> beforeBranches,
                                    Map<String, BranchView> afterBranches,
                                    String nodeName, VersionDiffVo vo) {
        List<String> beforeOrder = before.branches().stream()
                .map(BranchView::id)
                .filter(afterBranches::containsKey)
                .toList();
        List<String> afterOrder = after.branches().stream()
                .map(BranchView::id)
                .filter(beforeBranches::containsKey)
                .toList();
        if (beforeOrder.size() < 2 || beforeOrder.equals(afterOrder)) {
            return;
        }
        String beforeText = branchNames(before.branches(), beforeOrder);
        String afterText = branchNames(after.branches(), afterOrder);
        addItem(vo, CATEGORY_CONDITION, CHANGE_REORDERED,
                "分支顺序变化：条件分支节点[" + nodeName + "]的优先级从「" + beforeText
                        + "」调整为「" + afterText + "」",
                after.id(), null, beforeText, afterText);
    }

    private static String branchNames(List<BranchView> branches, List<String> ids) {
        List<String> names = new ArrayList<>();
        for (String id : ids) {
            BranchView branch = branches.stream()
                    .filter(item -> item.id().equals(id))
                    .findFirst()
                    .orElse(null);
            names.add(DesignText.label(branch == null ? null : branch.name(), id));
        }
        return String.join(" → ", names);
    }

    private void compareDefaultBranch(ConditionNodeView before, ConditionNodeView after,
                                      String nodeName, VersionDiffVo vo) {
        DefaultBranchView oldDefault = before.defaultBranch();
        DefaultBranchView newDefault = after.defaultBranch();
        if (oldDefault == null && newDefault != null) {
            addItem(vo, CATEGORY_CONDITION, CHANGE_ADDED,
                    "新增默认分支：条件分支节点[" + nodeName + "]的默认分支["
                            + DesignText.label(newDefault.name(), newDefault.id()) + "]",
                    after.id(), newDefault.id(), null, newDefault.name());
        } else if (oldDefault != null && newDefault == null) {
            addItem(vo, CATEGORY_CONDITION, CHANGE_REMOVED,
                    "删除默认分支：条件分支节点[" + nodeName + "]的默认分支["
                            + DesignText.label(oldDefault.name(), oldDefault.id()) + "]",
                    after.id(), oldDefault.id(), oldDefault.name(), null);
        } else if (oldDefault != null && newDefault != null
                && !Objects.equals(oldDefault.name(), newDefault.name())) {
            addItem(vo, CATEGORY_CONDITION, CHANGE_RENAMED,
                    "默认分支改名：条件分支节点[" + nodeName + "]的默认分支["
                            + DesignText.label(oldDefault.name(), oldDefault.id()) + "]改为["
                            + DesignText.label(newDefault.name(), newDefault.id()) + "]",
                    after.id(), newDefault.id(), oldDefault.name(), newDefault.name());
        }
    }

    private void compareBranchGroups(ConditionNodeView conditionBefore, ConditionNodeView conditionAfter,
                                     BranchView before, BranchView after,
                                     Context context, VersionDiffVo vo) {
        String nodeName = DesignText.label(conditionAfter.name(), conditionAfter.id());
        String branchName = DesignText.label(after.name(), after.id());
        List<GroupView> oldGroups = before.groups();
        List<GroupView> newGroups = after.groups();
        int groupCount = Math.max(oldGroups.size(), newGroups.size());
        for (int index = 0; index < groupCount; index++) {
            GroupView oldGroup = index < oldGroups.size() ? oldGroups.get(index) : null;
            GroupView newGroup = index < newGroups.size() ? newGroups.get(index) : null;
            if (oldGroup == null) {
                addItem(vo, CATEGORY_CONDITION, CHANGE_ADDED,
                        "新增条件组：条件分支节点[" + nodeName + "]分支[" + branchName
                                + "]新增一组条件（" + groupText(newGroup, context) + "）",
                        conditionAfter.id(), after.id(), null, groupText(newGroup, context));
                continue;
            }
            if (newGroup == null) {
                addItem(vo, CATEGORY_CONDITION, CHANGE_REMOVED,
                        "删除条件组：条件分支节点[" + nodeName + "]分支[" + branchName
                                + "]删除一组条件（" + groupText(oldGroup, context) + "）",
                        conditionAfter.id(), after.id(), groupText(oldGroup, context), null);
                continue;
            }
            compareGroupConditions(conditionAfter, after, oldGroup, newGroup, context, vo);
        }
    }

    private void compareGroupConditions(ConditionNodeView condition, BranchView branch,
                                        GroupView oldGroup, GroupView newGroup,
                                        Context context, VersionDiffVo vo) {
        String nodeName = DesignText.label(condition.name(), condition.id());
        String branchName = DesignText.label(branch.name(), branch.id());
        List<ConditionRuleView> oldRules = oldGroup.conditions();
        List<ConditionRuleView> newRules = newGroup.conditions();
        int count = Math.max(oldRules.size(), newRules.size());
        for (int index = 0; index < count; index++) {
            ConditionRuleView oldRule = index < oldRules.size() ? oldRules.get(index) : null;
            ConditionRuleView newRule = index < newRules.size() ? newRules.get(index) : null;
            if (oldRule == null) {
                String text = conditionText(newRule, context);
                addItem(vo, CATEGORY_CONDITION, CHANGE_ADDED,
                        "新增判断条件：条件分支节点[" + nodeName + "]分支[" + branchName + "]：" + text,
                        condition.id(), branch.id(), null, text);
                continue;
            }
            if (newRule == null) {
                String text = conditionText(oldRule, context);
                addItem(vo, CATEGORY_CONDITION, CHANGE_REMOVED,
                        "删除判断条件：条件分支节点[" + nodeName + "]分支[" + branchName + "]：" + text,
                        condition.id(), branch.id(), text, null);
                continue;
            }
            if (sameRule(oldRule, newRule)) {
                continue;
            }
            String beforeText = conditionText(oldRule, context);
            String afterText = conditionText(newRule, context);
            if (Objects.equals(oldRule.field(), newRule.field())
                    && Objects.equals(oldRule.operator(), newRule.operator())) {
                addItem(vo, CATEGORY_CONDITION, CHANGE_CHANGED,
                        "条件阈值变化：条件分支节点[" + nodeName + "]分支[" + branchName
                                + "]的字段[" + context.fieldLabel(newRule.field()) + "]判断从「"
                                + operatorValueText(oldRule) + "」改为「"
                                + operatorValueText(newRule) + "」",
                        condition.id(), branch.id(), beforeText, afterText);
            } else {
                addItem(vo, CATEGORY_CONDITION, CHANGE_CHANGED,
                        "判断条件变化：条件分支节点[" + nodeName + "]分支[" + branchName
                                + "]从「" + beforeText + "」改为「" + afterText + "」",
                        condition.id(), branch.id(), beforeText, afterText);
            }
        }
    }

    private static boolean sameRule(ConditionRuleView left, ConditionRuleView right) {
        return Objects.equals(left.field(), right.field())
                && Objects.equals(left.operator(), right.operator())
                && Objects.equals(left.value(), right.value())
                && Objects.equals(left.valueTo(), right.valueTo());
    }

    private String branchConditionsText(BranchView branch, Context context) {
        List<String> groups = new ArrayList<>();
        for (GroupView group : branch.groups()) {
            groups.add(groupText(group, context));
        }
        return groups.isEmpty() ? "未配置条件" : String.join(" 或 ", groups);
    }

    private String groupText(GroupView group, Context context) {
        if (group == null || group.conditions().isEmpty()) {
            return "未配置条件";
        }
        List<String> rules = new ArrayList<>();
        for (ConditionRuleView rule : group.conditions()) {
            rules.add(conditionText(rule, context));
        }
        return String.join(" 且 ", rules);
    }

    private String conditionText(ConditionRuleView rule, Context context) {
        String field = StringUtils.hasText(rule.field())
                ? context.fieldLabel(rule.field()) : "未设置字段";
        return field + " " + operatorValueText(rule);
    }

    private static String operatorValueText(ConditionRuleView rule) {
        ConditionOperator operator = ConditionOperator.of(rule.operator());
        if (operator == ConditionOperator.IS_TRUE || operator == ConditionOperator.IS_FALSE
                || operator == ConditionOperator.IS_EMPTY) {
            return operatorLabel(rule.operator());
        }
        if (operator == ConditionOperator.BETWEEN) {
            return operatorLabel(rule.operator()) + " " + nullToEmpty(rule.value())
                    + " 至 " + nullToEmpty(rule.valueTo());
        }
        String value = nullToEmpty(rule.value());
        return value.isEmpty() ? operatorLabel(rule.operator())
                : operatorLabel(rule.operator()) + " " + value;
    }

    private static String operatorLabel(String operator) {
        ConditionOperator parsed = ConditionOperator.of(operator);
        if (parsed != null) {
            return parsed.label();
        }
        return StringUtils.hasText(operator) ? operator : "未设置比较方式";
    }

    // ------------------------------------------------------------------
    // 审批人来源与目标
    // ------------------------------------------------------------------

    private void compareApprovers(Context context, VersionDiffVo vo) {
        for (NodeView node : context.candidate.nodes.values()) {
            if (!node.approval()) {
                continue;
            }
            NodeView before = context.baseline.nodes.get(node.id());
            if (before == null || !before.approval()) {
                continue;
            }
            if (sameApprover(before.approver(), node.approver())) {
                continue;
            }
            String beforeText = context.approverLabel(before.approver());
            String afterText = context.approverLabel(node.approver());
            addItem(vo, CATEGORY_APPROVER, CHANGE_CHANGED,
                    "审批人变化：审批节点[" + DesignText.label(node.name(), node.id()) + "]从「" + beforeText
                            + "」改为「" + afterText + "」",
                    node.id(), null, beforeText, afterText);
        }
    }

    // ------------------------------------------------------------------
    // 审批方式（或签/会签）、办理时限与备用审批人
    // ------------------------------------------------------------------

    private void compareApprovalModes(Context context, VersionDiffVo vo) {
        for (NodeView node : context.candidate.nodes.values()) {
            if (!node.approval()) {
                continue;
            }
            NodeView before = context.baseline.nodes.get(node.id());
            if (before == null || !before.approval()) {
                continue;
            }
            if (Objects.equals(normalizeApprovalMode(before.approvalMode()),
                    normalizeApprovalMode(node.approvalMode()))) {
                continue;
            }
            String beforeText = approvalModeLabel(before.approvalMode());
            String afterText = approvalModeLabel(node.approvalMode());
            addItem(vo, CATEGORY_APPROVAL_MODE, CHANGE_CHANGED,
                    "审批方式变化：审批节点[" + DesignText.label(node.name(), node.id()) + "]从「"
                            + beforeText + "」改为「" + afterText + "」",
                    node.id(), null, beforeText, afterText);
        }
    }

    private void compareTimeLimits(Context context, VersionDiffVo vo) {
        for (NodeView node : context.candidate.nodes.values()) {
            if (!node.approval()) {
                continue;
            }
            NodeView before = context.baseline.nodes.get(node.id());
            if (before == null || !before.approval()) {
                continue;
            }
            if (Objects.equals(before.timeLimitHours(), node.timeLimitHours())) {
                continue;
            }
            String beforeText = timeLimitLabel(before.timeLimitHours());
            String afterText = timeLimitLabel(node.timeLimitHours());
            addItem(vo, CATEGORY_TIME_LIMIT, CHANGE_CHANGED,
                    "办理时限变化：审批节点[" + DesignText.label(node.name(), node.id()) + "]从「"
                            + beforeText + "」改为「" + afterText + "」",
                    node.id(), null, beforeText, afterText);
        }
    }

    private void compareBackupApprovers(Context context, VersionDiffVo vo) {
        for (NodeView node : context.candidate.nodes.values()) {
            if (!node.approval()) {
                continue;
            }
            NodeView before = context.baseline.nodes.get(node.id());
            if (before == null || !before.approval()) {
                continue;
            }
            if (sameApprover(before.backupApprover(), node.backupApprover())) {
                continue;
            }
            String beforeText = context.approverLabel(before.backupApprover());
            String afterText = context.approverLabel(node.backupApprover());
            addItem(vo, CATEGORY_BACKUP_APPROVER, CHANGE_CHANGED,
                    "备用审批人变化：审批节点[" + DesignText.label(node.name(), node.id()) + "]从「"
                            + beforeText + "」改为「" + afterText + "」",
                    node.id(), null, beforeText, afterText);
        }
    }

    private static String normalizeApprovalMode(String mode) {
        if (!StringUtils.hasText(mode)) {
            return ApprovalMode.OR.name();
        }
        String trimmed = mode.trim();
        ApprovalMode parsed = ApprovalMode.of(trimmed);
        return parsed == null ? trimmed : parsed.name();
    }

    private static String approvalModeLabel(String mode) {
        if (!StringUtils.hasText(mode)) {
            return ApprovalMode.OR.label();
        }
        ApprovalMode parsed = ApprovalMode.of(mode.trim());
        return parsed == null ? mode.trim() : parsed.label();
    }

    private static String timeLimitLabel(Integer hours) {
        return hours == null ? "不限时" : hours + " 小时";
    }

    private static boolean hasBackupApprover(NodeView node) {
        return node != null && node.backupApprover() != null
                && StringUtils.hasText(node.backupApprover().sourceType());
    }

    private static boolean sameApprover(ApproverView left, ApproverView right) {
        return Objects.equals(left == null ? null : left.sourceType(),
                right == null ? null : right.sourceType())
                && Objects.equals(left == null ? null : left.targetId(),
                right == null ? null : right.targetId())
                && Objects.equals(left == null ? null : left.assignee(),
                right == null ? null : right.assignee());
    }

    // ------------------------------------------------------------------
    // 自审策略
    // ------------------------------------------------------------------

    private void compareSelfApproval(Context context, VersionDiffVo vo) {
        for (NodeView node : context.candidate.nodes.values()) {
            if (!node.approval()) {
                continue;
            }
            NodeView before = context.baseline.nodes.get(node.id());
            if (before == null || !before.approval()) {
                continue;
            }
            if (sameSelfApproval(before.selfApproval(), node.selfApproval())) {
                continue;
            }
            String beforeText = context.selfApprovalLabel(before.selfApproval());
            String afterText = context.selfApprovalLabel(node.selfApproval());
            addItem(vo, CATEGORY_SELF_APPROVAL, CHANGE_CHANGED,
                    "自审策略变化：审批节点[" + DesignText.label(node.name(), node.id()) + "]从「"
                            + beforeText + "」改为「" + afterText + "」",
                    node.id(), null, beforeText, afterText);
        }
    }

    private static boolean sameSelfApproval(SelfApprovalView left, SelfApprovalView right) {
        String leftMode = normalizeMode(left);
        String rightMode = normalizeMode(right);
        if (!Objects.equals(leftMode, rightMode)) {
            return false;
        }
        if (!SelfApprovalMode.TRANSFER.name().equals(leftMode)) {
            return true;
        }
        return Objects.equals(left == null ? null : left.transferUser(),
                right == null ? null : right.transferUser());
    }

    private static String normalizeMode(SelfApprovalView self) {
        if (self == null) {
            return "LEGACY";
        }
        SelfApprovalMode mode = SelfApprovalMode.of(self.mode());
        return mode == null ? SelfApprovalMode.DENY.name() : mode.name();
    }

    // ------------------------------------------------------------------
    // 表单字段与必填性
    // ------------------------------------------------------------------

    private void compareFormFields(Snapshot baseline, Snapshot candidate, VersionDiffVo vo) {
        for (FieldInfo field : candidate.fields.values()) {
            FieldInfo before = baseline.fields.get(field.field());
            if (before == null) {
                addItem(vo, CATEGORY_FORM, CHANGE_ADDED,
                        "新增表单字段[" + fieldDisplay(field) + "]（"
                                + (field.required() ? "必填" : "选填") + "）",
                        null, null, null, field.title());
                continue;
            }
            if (!Objects.equals(before.title(), field.title())) {
                addItem(vo, CATEGORY_FORM, CHANGE_CHANGED,
                        "表单字段[" + field.field() + "]标题从「" + nullToDash(before.title())
                                + "」改为「" + nullToDash(field.title()) + "」",
                        null, null, before.title(), field.title());
            }
            if (before.required() != field.required()) {
                addItem(vo, CATEGORY_FORM, CHANGE_CHANGED,
                        "表单字段[" + fieldDisplay(field) + "]由"
                                + (before.required() ? "必填改为选填" : "选填改为必填"),
                        null, null, String.valueOf(before.required()), String.valueOf(field.required()));
            }
            if (!Objects.equals(before.type(), field.type())) {
                addItem(vo, CATEGORY_FORM, CHANGE_CHANGED,
                        "表单字段[" + fieldDisplay(field) + "]控件类型从「" + nullToDash(before.type())
                                + "」改为「" + nullToDash(field.type()) + "」",
                        null, null, before.type(), field.type());
            }
        }
        for (FieldInfo field : baseline.fields.values()) {
            if (!candidate.fields.containsKey(field.field())) {
                addItem(vo, CATEGORY_FORM, CHANGE_REMOVED,
                        "删除表单字段[" + fieldDisplay(field) + "]",
                        null, null, field.title(), null);
            }
        }
    }

    // ------------------------------------------------------------------
    // 快照与解析
    // ------------------------------------------------------------------

    private Snapshot snapshotOf(ProcessTemplate version, List<ConditionFieldDefinition> catalog) {
        String source = version.getProcessSource() == null
                ? ApprovalTemplateSupport.来源_上传 : version.getProcessSource();
        LinkedHashMap<String, FieldInfo> fields = parseFormFields(version.getFormProps());
        if (ApprovalTemplateSupport.来源_可视化.equals(source)) {
            return visualSnapshot(version, source, fields);
        }
        return uploadSnapshot(version, source, fields);
    }

    private Snapshot visualSnapshot(ProcessTemplate version, String source,
                                    LinkedHashMap<String, FieldInfo> fields) {
        LinkedHashMap<String, NodeView> nodes = new LinkedHashMap<>();
        List<String> approvalOrder = new ArrayList<>();
        ProcessDesignDefinition.Definition definition = null;
        try {
            definition = ProcessDesignDefinition.parseForSaveModel(version.getDesignDefinition());
        } catch (IllegalArgumentException ignored) {
            // 损坏的设计定义由发布检查阻断；差异报告仍按可解析部分输出。
        }
        if (definition != null) {
            collectDesignNodes(definition.nodes(), nodes, approvalOrder, new Location("", "主流程"));
        }
        return new Snapshot(source, version.getProcessDefinitionKey(), version.getProcessDefinitionPath(),
                nodes, approvalOrder, fields);
    }

    private static void collectDesignNodes(List<ProcessDesignDefinition.DesignNode> designNodes,
                                           LinkedHashMap<String, NodeView> nodes,
                                           List<String> approvalOrder, Location path) {
        if (designNodes == null) {
            return;
        }
        int index = 0;
        for (ProcessDesignDefinition.DesignNode designNode : designNodes) {
            Location location = path.at(++index);
            if (designNode instanceof ProcessDesignDefinition.Node approval) {
                ApproverView approver = new ApproverView(
                        approval.approver() == null ? null : approval.approver().sourceType(),
                        approval.approver() == null ? null : approval.approver().targetId(),
                        null);
                ApproverView backup = approval.backupApprover() == null
                        || approval.backupApprover().isEmpty() ? null
                        : new ApproverView(approval.backupApprover().sourceType(),
                        approval.backupApprover().targetId(), null);
                ProcessDesignDefinition.SelfApproval self = approval.selfApproval() == null
                        ? ProcessDesignDefinition.SelfApproval.DEFAULT : approval.selfApproval();
                nodes.put(approval.id(), new NodeView(approval.id(), approval.name(), NodeKind.APPROVAL,
                        approver, backup, new SelfApprovalView(self.mode(), self.transferUser()),
                        approval.approvalMode(), approval.timeLimitHours(),
                        null, null, location));
                approvalOrder.add(approval.id());
            } else if (designNode instanceof ProcessDesignDefinition.ConditionNode condition) {
                List<BranchView> branches = new ArrayList<>();
                for (ProcessDesignDefinition.Branch branch : condition.branches()) {
                    branches.add(new BranchView(branch.id(), branch.name(),
                            convertGroups(branch.groups()), branch.nodes()));
                    collectDesignNodes(branch.nodes(), nodes, approvalOrder,
                            location.branch(condition, branch.id(), branch.name()));
                }
                DefaultBranchView defaultBranch = condition.defaultBranch() == null ? null
                        : new DefaultBranchView(condition.defaultBranch().id(),
                        condition.defaultBranch().name(), condition.defaultBranch().nodes());
                nodes.put(condition.id(), new NodeView(condition.id(), condition.name(),
                        NodeKind.CONDITION, null, null, null, null, null,
                        new ConditionNodeView(condition.id(), condition.name(),
                                branches, defaultBranch), null, location));
                if (condition.defaultBranch() != null) {
                    collectDesignNodes(condition.defaultBranch().nodes(), nodes, approvalOrder,
                            location.branch(condition, condition.defaultBranch().id(),
                                    condition.defaultBranch().name()));
                }
            } else if (designNode instanceof ProcessDesignDefinition.ParallelNode parallel) {
                List<ParallelPathView> paths = new ArrayList<>();
                for (ProcessDesignDefinition.ParallelPath parallelPath : parallel.paths()) {
                    paths.add(new ParallelPathView(parallelPath.id(), parallelPath.name(),
                            parallelPath.nodes()));
                }
                nodes.put(parallel.id(), new NodeView(parallel.id(), parallel.name(),
                        NodeKind.PARALLEL, null, null, null, null, null, null,
                        new ParallelView(parallel.id(), parallel.name(), paths), location));
                for (ProcessDesignDefinition.ParallelPath parallelPath : parallel.paths()) {
                    collectDesignNodes(parallelPath.nodes(), nodes, approvalOrder,
                            location.path(parallel, parallelPath));
                }
            }
        }
    }

    private static List<GroupView> convertGroups(
            List<ProcessDesignDefinition.ConditionGroup> groups) {
        List<GroupView> converted = new ArrayList<>();
        if (groups == null) {
            return converted;
        }
        for (ProcessDesignDefinition.ConditionGroup group : groups) {
            List<ConditionRuleView> rules = new ArrayList<>();
            if (group.conditions() != null) {
                for (ProcessDesignDefinition.Condition condition : group.conditions()) {
                    rules.add(new ConditionRuleView(condition.field(), condition.operator(),
                            condition.value(), condition.valueTo()));
                }
            }
            converted.add(new GroupView(rules));
        }
        return converted;
    }

    private Snapshot uploadSnapshot(ProcessTemplate version, String source,
                                    LinkedHashMap<String, FieldInfo> fields) {
        LinkedHashMap<String, NodeView> nodes = new LinkedHashMap<>();
        List<String> approvalOrder = new ArrayList<>();
        List<ProcessApproverRule> rules = version.getId() == null
                ? List.of() : approverRuleService.findRules(version.getId());
        Map<String, ProcessApproverRule> ruleByKey = new LinkedHashMap<>();
        if (rules != null) {
            for (ProcessApproverRule rule : rules) {
                if (rule != null && StringUtils.hasText(rule.getTaskDefinitionKey())) {
                    ruleByKey.put(rule.getTaskDefinitionKey().trim(), rule);
                }
            }
        }
        List<BpmnUserTasks.UserTaskRef> tasks = uploadTasks(version);
        Set<String> seen = new LinkedHashSet<>();
        for (BpmnUserTasks.UserTaskRef task : tasks) {
            seen.add(task.key());
            ProcessApproverRule rule = ruleByKey.get(task.key());
            ApproverView approver = rule != null
                    ? new ApproverView(rule.getSourceType(), rule.getTargetId(), null)
                    : (StringUtils.hasText(task.assignee())
                    ? new ApproverView("BPMN_ASSIGNEE", null, task.assignee())
                    : new ApproverView(null, null, null));
            String name = StringUtils.hasText(task.name()) ? task.name() : task.key();
            nodes.put(task.key(), new NodeView(task.key(), name, NodeKind.APPROVAL,
                    approver, null, null, null, null, null, null, null));
            approvalOrder.add(task.key());
        }
        for (Map.Entry<String, ProcessApproverRule> entry : ruleByKey.entrySet()) {
            if (seen.contains(entry.getKey())) {
                continue;
            }
            ProcessApproverRule rule = entry.getValue();
            nodes.put(entry.getKey(), new NodeView(entry.getKey(), entry.getKey(), NodeKind.APPROVAL,
                    new ApproverView(rule.getSourceType(), rule.getTargetId(), null), null,
                    null, null, null, null, null, null));
            approvalOrder.add(entry.getKey());
        }
        return new Snapshot(source, version.getProcessDefinitionKey(), version.getProcessDefinitionPath(),
                nodes, approvalOrder, fields);
    }

    private List<BpmnUserTasks.UserTaskRef> uploadTasks(ProcessTemplate version) {
        String path = version.getProcessDefinitionPath();
        String key = version.getProcessDefinitionKey();
        if (!StringUtils.hasText(path) || !StringUtils.hasText(key)) {
            return List.of();
        }
        try (InputStream content = processDefinitionStorage.open(path)) {
            if (content == null) {
                return List.of();
            }
            return BpmnUserTasks.parse(content.readAllBytes(), key);
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private static LinkedHashMap<String, FieldInfo> parseFormFields(String formProps) {
        LinkedHashMap<String, FieldInfo> fields = new LinkedHashMap<>();
        for (FormFieldExtractor.RawField raw : FormFieldExtractor.extract(formProps)) {
            fields.putIfAbsent(raw.field(),
                    new FieldInfo(raw.field(), raw.title(), raw.required(), raw.type()));
        }
        return fields;
    }

    // ------------------------------------------------------------------
    // 摘要与文案辅助
    // ------------------------------------------------------------------

    private static String changeSummary(VersionDiffVo vo, Integer baselineVersionNo) {
        String baselineLabel = baselineVersionNo == null ? "当前生效版本" : "V" + baselineVersionNo;
        if (vo.getItems().isEmpty()) {
            return "与当前生效版本 " + baselineLabel + " 相比无业务变化";
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (VersionDiffItemVo item : vo.getItems()) {
            counts.merge(item.getCategory(), 1, Integer::sum);
        }
        List<String> parts = new ArrayList<>();
        appendCount(parts, counts, CATEGORY_NODE, "节点");
        appendCount(parts, counts, CATEGORY_PARALLEL, "并行结构");
        appendCount(parts, counts, CATEGORY_CONDITION, "条件");
        appendCount(parts, counts, CATEGORY_APPROVER, "审批人");
        appendCount(parts, counts, CATEGORY_APPROVAL_MODE, "审批方式");
        appendCount(parts, counts, CATEGORY_TIME_LIMIT, "办理时限");
        appendCount(parts, counts, CATEGORY_SELF_APPROVAL, "自审策略");
        appendCount(parts, counts, CATEGORY_BACKUP_APPROVER, "备用审批人");
        appendCount(parts, counts, CATEGORY_FORM, "表单");
        appendCount(parts, counts, CATEGORY_SOURCE, "流程来源");
        return "与 " + baselineLabel + " 相比：" + String.join("、", parts);
    }

    private static void appendCount(List<String> parts, Map<String, Integer> counts,
                                    String category, String label) {
        Integer count = counts.get(category);
        if (count != null && count > 0) {
            parts.add(label + " " + count + " 项");
        }
    }

    private static void addItem(VersionDiffVo vo, String category, String changeType,
                                String message, String nodeId, String branchId,
                                String before, String after) {
        VersionDiffItemVo item = new VersionDiffItemVo();
        item.setCategory(category);
        item.setChangeType(changeType);
        item.setMessage(message);
        item.setNodeId(nodeId);
        item.setBranchId(branchId);
        item.setBefore(before);
        item.setAfter(after);
        vo.getItems().add(item);
    }

    private static String conditionNodeSuffix(ConditionNodeView condition) {
        if (condition == null) {
            return "";
        }
        String branches = condition.branches().isEmpty() ? "无"
                : condition.branches().stream()
                .map(branch -> DesignText.label(branch.name(), branch.id()))
                .reduce((left, right) -> left + " → " + right)
                .orElse("");
        String defaultName = condition.defaultBranch() == null ? "未配置"
                : DesignText.label(condition.defaultBranch().name(), condition.defaultBranch().id());
        return "（条件分支：" + branches + "；默认分支：" + defaultName + "）";
    }

    private String approvalNodeSuffix(NodeView node, Context context) {
        StringBuilder suffix = new StringBuilder("（审批人：")
                .append(context.approverLabel(node.approver()))
                .append(selfApprovalSuffix(node, context));
        if (ApprovalMode.COUNTERSIGN.name().equals(normalizeApprovalMode(node.approvalMode()))) {
            suffix.append("，审批方式：").append(approvalModeLabel(node.approvalMode()));
        }
        if (node.timeLimitHours() != null) {
            suffix.append("，办理时限：").append(timeLimitLabel(node.timeLimitHours()));
        }
        if (hasBackupApprover(node)) {
            suffix.append("，备用审批人：").append(context.approverLabel(node.backupApprover()));
        }
        return suffix.append("）").toString();
    }

    private static String parallelNodeSuffix(ParallelView parallel) {
        if (parallel == null) {
            return "";
        }
        List<String> names = new ArrayList<>();
        for (ParallelPathView path : parallel.paths()) {
            names.add(DesignText.label(path.name(), path.id()));
        }
        return "（并行路径：" + (names.isEmpty() ? "无" : String.join(" → ", names)) + "）";
    }

    private static String selfApprovalSuffix(NodeView node, Context context) {
        if (node.selfApproval() == null) {
            return "";
        }
        SelfApprovalMode mode = SelfApprovalMode.of(node.selfApproval().mode());
        if (mode == SelfApprovalMode.ALLOW || mode == SelfApprovalMode.TRANSFER) {
            return "，自审策略：" + context.selfApprovalLabel(node.selfApproval());
        }
        return "";
    }

    private static String fieldDisplay(FieldInfo field) {
        if (field == null) {
            return "";
        }
        if (!StringUtils.hasText(field.title()) || field.title().equals(field.field())) {
            return field.field();
        }
        return field.title() + "(" + field.field() + ")";
    }

    private static String nullToDash(String value) {
        return value == null ? "—" : value;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String sourceLabel(String source) {
        if (ApprovalTemplateSupport.来源_可视化.equals(source)) {
            return "可视化设计";
        }
        if (ApprovalTemplateSupport.来源_上传.equals(source)) {
            return "流程 zip";
        }
        return nullToDash(source);
    }

    // ------------------------------------------------------------------
    // 内部结构
    // ------------------------------------------------------------------

    private record Snapshot(
            String source,
            String processDefinitionKey,
            String processDefinitionPath,
            LinkedHashMap<String, NodeView> nodes,
            List<String> approvalOrder,
            LinkedHashMap<String, FieldInfo> fields) {
    }

    // 只比较稳定标识与结构位置，避免分支改名被误报为审批节点移动。
    private record Location(String key, String label) {
        Location at(int index) {
            return new Location(key + "/" + index, label + "第" + index + "步");
        }

        Location branch(ProcessDesignDefinition.ConditionNode condition, String id, String name) {
            return new Location(key + "/" + condition.id() + "/" + id,
                    label + " → " + DesignText.label(condition.name(), condition.id())
                            + " / " + DesignText.label(name, id) + " → ");
        }

        Location path(ProcessDesignDefinition.ParallelNode parallel,
                      ProcessDesignDefinition.ParallelPath path) {
            return new Location(key + "/" + parallel.id() + "/" + path.id(),
                    label + " → 并行节点[" + DesignText.label(parallel.name(), parallel.id())
                            + "] / 路径[" + DesignText.label(path.name(), path.id()) + "] → ");
        }
    }

    private enum NodeKind {
        APPROVAL, CONDITION, PARALLEL
    }

    private record NodeView(
            String id,
            String name,
            NodeKind kind,
            ApproverView approver,
            ApproverView backupApprover,
            SelfApprovalView selfApproval,
            String approvalMode,
            Integer timeLimitHours,
            ConditionNodeView conditionView,
            ParallelView parallelView,
            Location location) {

        boolean condition() {
            return kind == NodeKind.CONDITION;
        }

        boolean parallel() {
            return kind == NodeKind.PARALLEL;
        }

        boolean approval() {
            return kind == NodeKind.APPROVAL;
        }
    }

    private record ParallelView(String id, String name, List<ParallelPathView> paths) {
    }

    private record ParallelPathView(
            String id,
            String name,
            List<ProcessDesignDefinition.DesignNode> nodes) {
    }

    private record ApproverView(String sourceType, Long targetId, String assignee) {
    }

    private record SelfApprovalView(String mode, Long transferUser) {
    }

    private record ConditionNodeView(
            String id,
            String name,
            List<BranchView> branches,
            DefaultBranchView defaultBranch) {
    }

    private record BranchView(
            String id,
            String name,
            List<GroupView> groups,
            List<ProcessDesignDefinition.DesignNode> nodes) {
    }

    private record DefaultBranchView(
            String id,
            String name,
            List<ProcessDesignDefinition.DesignNode> nodes) {
    }

    private record GroupView(List<ConditionRuleView> conditions) {
    }

    private record ConditionRuleView(String field, String operator, String value, String valueTo) {
    }

    private record FieldInfo(String field, String title, boolean required, String type) {
    }

    /**
     * 单次差异计算的上下文：字段业务名与组织目标名称按需解析一次。
     */
    private final class Context {
        private final Snapshot baseline;
        private final Snapshot candidate;
        private final Map<String, String> fieldTitles = new LinkedHashMap<>();
        private final Set<Long> referencedUserIds = new LinkedHashSet<>();
        private final Set<Long> referencedRoleIds = new LinkedHashSet<>();
        private final Set<Long> referencedPostIds = new LinkedHashSet<>();
        private Map<Long, String> userNames;
        private Map<Long, String> roleNames;
        private Map<Long, String> postNames;

        private Context(Snapshot baseline, Snapshot candidate,
                        List<ConditionFieldDefinition> catalog) {
            this.baseline = baseline;
            this.candidate = candidate;
            if (catalog != null) {
                for (ConditionFieldDefinition field : catalog) {
                    if (field != null && StringUtils.hasText(field.field())
                            && StringUtils.hasText(field.label())
                            && !field.label().equals(field.field())) {
                        fieldTitles.put(field.field(), field.label());
                    }
                }
            }
            for (FieldInfo field : baseline.fields.values()) {
                fieldTitles.put(field.field(), field.title());
            }
            for (FieldInfo field : candidate.fields.values()) {
                fieldTitles.put(field.field(), field.title());
            }
            collectOrganisationReferences(baseline);
            collectOrganisationReferences(candidate);
        }

        /** 先收集两份快照实际引用的组织目标 id，标签回显时按 id 集合批量查询（review #587）。 */
        private void collectOrganisationReferences(Snapshot snapshot) {
            if (snapshot == null) {
                return;
            }
            for (NodeView node : snapshot.nodes.values()) {
                collectApproverReference(node.approver());
                collectApproverReference(node.backupApprover());
                SelfApprovalView selfApproval = node.selfApproval();
                if (selfApproval != null && selfApproval.transferUser() != null) {
                    referencedUserIds.add(selfApproval.transferUser());
                }
            }
        }

        private void collectApproverReference(ApproverView approver) {
            if (approver == null || approver.targetId() == null) {
                return;
            }
            ApproverSourceType type = approver.sourceType() == null
                    ? null : ApproverSourceType.of(approver.sourceType());
            if (type == ApproverSourceType.USER) {
                referencedUserIds.add(approver.targetId());
            } else if (type == ApproverSourceType.ROLE) {
                referencedRoleIds.add(approver.targetId());
            } else if (type == ApproverSourceType.POST) {
                referencedPostIds.add(approver.targetId());
            }
        }

        private String fieldLabel(String field) {
            if (!StringUtils.hasText(field)) {
                return "未设置字段";
            }
            String title = fieldTitles.get(field);
            if (!StringUtils.hasText(title) || title.equals(field)) {
                return field;
            }
            return title + "(" + field + ")";
        }

        private String approverLabel(ApproverView approver) {
            if (approver == null || !StringUtils.hasText(approver.sourceType())) {
                return "未配置";
            }
            ApproverSourceType type = ApproverSourceType.of(approver.sourceType());
            if (type == null) {
                if ("BPMN_ASSIGNEE".equals(approver.sourceType())) {
                    return StringUtils.hasText(approver.assignee())
                            ? "BPMN 写死（" + approver.assignee() + "）" : "BPMN 写死";
                }
                return approver.sourceType();
            }
            return switch (type) {
                case USER -> "指定人员（" + (approver.targetId() == null
                        ? "未指定目标" : userLabel(approver.targetId())) + "）";
                case DEPT_LEADER -> "部门负责人";
                case OLD_DEPT_LEADER -> "原部门负责人";
                case NEW_DEPT_LEADER -> "目标部门负责人";
                case ROLE -> "角色（" + (approver.targetId() == null
                        ? "未指定目标" : roleLabel(approver.targetId())) + "）";
                case POST -> "岗位（" + (approver.targetId() == null
                        ? "未指定目标" : postLabel(approver.targetId())) + "）";
            };
        }

        private String selfApprovalLabel(SelfApprovalView self) {
            if (self == null) {
                return "沿用旧模板规则";
            }
            SelfApprovalMode mode = SelfApprovalMode.of(self.mode());
            if (mode == null) {
                mode = SelfApprovalMode.DENY;
            }
            return switch (mode) {
                case DENY -> "禁止自审";
                case ALLOW -> "允许自审";
                case TRANSFER -> "转交指定人员（" + (self.transferUser() == null
                        ? "未指定转交人" : userLabel(self.transferUser())) + "）";
            };
        }

        private String userLabel(Long userId) {
            if (userNames == null) {
                userNames = new LinkedHashMap<>();
                if (!referencedUserIds.isEmpty()) {
                    List<SysUser> users = orgReadRepository.listEnabledUsersByIds(referencedUserIds);
                    for (SysUser user : users == null ? List.<SysUser>of() : users) {
                        if (user != null && user.getId() != null) {
                            String name = StringUtils.hasText(user.getName())
                                    ? user.getName() : user.getUsername();
                            userNames.put(user.getId(), StringUtils.hasText(name) ? name : "#" + user.getId());
                        }
                    }
                }
            }
            return userNames.getOrDefault(userId, "#" + userId);
        }

        private String roleLabel(Long roleId) {
            if (roleNames == null) {
                roleNames = new LinkedHashMap<>();
                if (!referencedRoleIds.isEmpty()) {
                    List<SysRole> roles = orgReadRepository.listAliveRolesByIds(referencedRoleIds);
                    for (SysRole role : roles == null ? List.<SysRole>of() : roles) {
                        if (role != null && role.getId() != null) {
                            roleNames.put(role.getId(), StringUtils.hasText(role.getRoleName())
                                    ? role.getRoleName() : "#" + role.getId());
                        }
                    }
                }
            }
            return roleNames.getOrDefault(roleId, "#" + roleId);
        }

        private String postLabel(Long postId) {
            if (postNames == null) {
                postNames = new LinkedHashMap<>();
                if (!referencedPostIds.isEmpty()) {
                    List<SysPost> posts = orgReadRepository.listEnabledPostsByIds(referencedPostIds);
                    for (SysPost post : posts == null ? List.<SysPost>of() : posts) {
                        if (post != null && post.getId() != null) {
                            postNames.put(post.getId(), StringUtils.hasText(post.getName())
                                    ? post.getName() : "#" + post.getId());
                        }
                    }
                }
            }
            return postNames.getOrDefault(postId, "#" + postId);
        }
    }
}
