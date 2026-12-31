package com.lautung.lingshu.oa.process.design;

import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.Approver;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.Branch;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.Condition;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.ConditionGroup;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.ConditionNode;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.DefaultBranch;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.Definition;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.DesignNode;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.Node;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.ParallelNode;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.ParallelPath;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.SelfApproval;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 流程片段插入（#609，审批二期 P8a）：把片段定义作为独立副本插入目标模板设计——
 * 所有节点、条件、分支与路径标识重新生成且全局唯一，不共享引用；插入位置在指定锚点节点
 * 之后（同层/同容器），未指定锚点则追加到顶层末尾。插入结果按目标模板定义重新做保存侧
 * 结构校验（三层嵌套、并行不嵌套、默认分支固定等），非法插入明确拒绝且不返回残缺设计。
 */
public final class ProcessFragmentInstantiator {

    public static final String EMPTY_FRAGMENT_MESSAGE = "流程片段至少需要一个节点";
    public static final String UNSUPPORTED_FRAGMENT_NODE_MESSAGE = "流程片段只支持连续审批节点或条件分支";
    public static final String ANCHOR_NOT_FOUND_MESSAGE = "插入位置节点不存在";

    private static final Pattern NODE_ID = Pattern.compile("^node_(\\d+)$");
    private static final Pattern CONDITION_ID = Pattern.compile("^cond_(\\d+)$");
    private static final Pattern BRANCH_ID = Pattern.compile("^branch_(\\d+)$");

    private ProcessFragmentInstantiator() {
    }

    /** 片段插入结果：目标模板完整设计定义（JSON）与本次插入的顶层新节点标识（按插入顺序）。 */
    public record InsertResult(String designDefinition, List<String> insertedNodeIds) {
    }

    /**
     * 解析并校验片段定义：保存与插入共用入口。允许暂缺审批人/条件阈值（与模板保存同口径），
     * 但片段必须非空、顶层只含审批节点或条件分支（不含并行节点与子流程引用），
     * 条件分支必须保留固定默认分支。
     */
    public static Definition requireFragmentDefinition(String json) {
        Definition definition = ProcessDesignDefinition.parseForSaveModel(json);
        if (definition.nodes().isEmpty()) {
            throw new IllegalArgumentException(EMPTY_FRAGMENT_MESSAGE);
        }
        for (DesignNode node : definition.nodes()) {
            if (node instanceof ParallelNode) {
                throw new IllegalArgumentException(UNSUPPORTED_FRAGMENT_NODE_MESSAGE);
            }
            validateFragmentNode(node);
        }
        return definition;
    }

    private static void validateFragmentNode(DesignNode node) {
        if (node instanceof ParallelNode) {
            throw new IllegalArgumentException(UNSUPPORTED_FRAGMENT_NODE_MESSAGE);
        }
        if (!(node instanceof ConditionNode condition)) {
            return;
        }
        if (condition.defaultBranch() == null) {
            throw new IllegalArgumentException("条件分支节点[" + condition.name() + "]缺少默认分支");
        }
        for (Branch branch : condition.branches()) {
            for (DesignNode child : branch.nodes()) {
                validateFragmentNode(child);
            }
        }
        for (DesignNode child : condition.defaultBranch().nodes()) {
            validateFragmentNode(child);
        }
    }

    /**
     * 把片段（深拷贝 + 全新标识）插入目标设计：afterNodeId 为空时追加到顶层末尾；否则
     * 插入到该锚点节点之后、与锚点同一容器（顶层/条件分支/默认分支/并行路径）。
     * 插入后按目标模板重新校验结构约束，失败抛 {@link IllegalArgumentException} 且不返回设计。
     */
    public static InsertResult insert(String targetDesignDefinition, String fragmentDefinition,
                                      String afterNodeId) {
        Definition target = ProcessDesignDefinition.parseForSaveModel(targetDesignDefinition);
        Definition fragment = requireFragmentDefinition(fragmentDefinition);
        IdAllocator allocator = new IdAllocator(target.nodes(), fragment.nodes());
        List<DesignNode> copies = new ArrayList<>();
        for (DesignNode node : fragment.nodes()) {
            copies.add(copyNode(node, allocator));
        }
        String anchor = afterNodeId == null ? "" : afterNodeId.trim();
        List<DesignNode> mergedNodes;
        if (anchor.isEmpty()) {
            mergedNodes = new ArrayList<>(target.nodes());
            mergedNodes.addAll(copies);
        } else {
            List<DesignNode> inserted = insertAfter(target.nodes(), anchor, copies);
            if (inserted == null) {
                throw new IllegalArgumentException(ANCHOR_NOT_FOUND_MESSAGE);
            }
            mergedNodes = inserted;
        }
        Definition merged = new Definition(ProcessDesignDefinition.SUPPORTED_VERSION, mergedNodes);
        String serialized = ProcessDesignDefinition.serialize(merged);
        // 目标模板重新校验：三层嵌套、并行不嵌套、标识唯一、默认分支合法等保存侧约束。
        ProcessDesignDefinition.parseForSaveModel(serialized);
        return new InsertResult(serialized, copies.stream().map(DesignNode::id).toList());
    }

    private static DesignNode copyNode(DesignNode node, IdAllocator allocator) {
        if (node instanceof Node approval) {
            Approver approver = approval.approver() == null ? Approver.EMPTY
                    : new Approver(approval.approver().sourceType(), approval.approver().targetId());
            Approver backup = approval.hasBackupApprover()
                    ? new Approver(approval.backupApprover().sourceType(),
                    approval.backupApprover().targetId())
                    : null;
            SelfApproval self = approval.selfApproval() == null ? SelfApproval.DEFAULT
                    : new SelfApproval(approval.selfApproval().mode(),
                    approval.selfApproval().transferUser());
            return Node.builder(allocator.nextNodeId(), approval.name(), approver,
                            approval.x(), approval.y())
                    .backupApprover(backup)
                    .selfApproval(self)
                    .approvalMode(approval.approvalMode())
                    .timeLimitHours(approval.timeLimitHours())
                    .build();
        }
        if (node instanceof ConditionNode condition) {
            String conditionId = allocator.nextConditionId();
            List<Branch> branches = new ArrayList<>();
            for (Branch branch : condition.branches()) {
                branches.add(new Branch(allocator.nextBranchId(), branch.name(),
                        copyGroups(branch.groups()), copyNodes(branch.nodes(), allocator)));
            }
            DefaultBranch defaultBranch = condition.defaultBranch() == null ? null
                    : new DefaultBranch(allocator.nextDefaultBranchId(conditionId),
                    condition.defaultBranch().name(),
                    copyNodes(condition.defaultBranch().nodes(), allocator));
            return new ConditionNode(conditionId, condition.name(), branches, defaultBranch,
                    condition.x(), condition.y());
        }
        throw new IllegalArgumentException(UNSUPPORTED_FRAGMENT_NODE_MESSAGE);
    }

    private static List<DesignNode> copyNodes(List<DesignNode> nodes, IdAllocator allocator) {
        List<DesignNode> copies = new ArrayList<>();
        for (DesignNode node : nodes) {
            copies.add(copyNode(node, allocator));
        }
        return copies;
    }

    private static List<ConditionGroup> copyGroups(List<ConditionGroup> groups) {
        List<ConditionGroup> copies = new ArrayList<>();
        for (ConditionGroup group : groups) {
            List<Condition> conditions = new ArrayList<>();
            for (Condition condition : group.conditions()) {
                conditions.add(new Condition(condition.field(), condition.operator(),
                        condition.value(), condition.valueTo()));
            }
            copies.add(new ConditionGroup(conditions));
        }
        return copies;
    }

    private static List<DesignNode> insertAfter(List<DesignNode> nodes, String anchorId,
                                                List<DesignNode> copies) {
        for (int index = 0; index < nodes.size(); index++) {
            if (anchorId.equals(nodes.get(index).id())) {
                List<DesignNode> result = new ArrayList<>(nodes);
                result.addAll(index + 1, copies);
                return result;
            }
        }
        for (int index = 0; index < nodes.size(); index++) {
            DesignNode changed = insertIntoNode(nodes.get(index), anchorId, copies);
            if (changed != null) {
                List<DesignNode> result = new ArrayList<>(nodes);
                result.set(index, changed);
                return result;
            }
        }
        return null;
    }

    private static DesignNode insertIntoNode(DesignNode node, String anchorId,
                                             List<DesignNode> copies) {
        if (node instanceof ConditionNode condition) {
            boolean changed = false;
            List<Branch> branches = new ArrayList<>();
            for (Branch branch : condition.branches()) {
                List<DesignNode> updated = insertAfter(branch.nodes(), anchorId, copies);
                if (updated == null) {
                    branches.add(branch);
                } else {
                    changed = true;
                    branches.add(new Branch(branch.id(), branch.name(), branch.groups(), updated));
                }
            }
            DefaultBranch defaultBranch = condition.defaultBranch();
            if (defaultBranch != null) {
                List<DesignNode> updated = insertAfter(defaultBranch.nodes(), anchorId, copies);
                if (updated != null) {
                    changed = true;
                    defaultBranch = new DefaultBranch(defaultBranch.id(), defaultBranch.name(), updated);
                }
            }
            if (!changed) {
                return null;
            }
            return new ConditionNode(condition.id(), condition.name(), branches, defaultBranch,
                    condition.x(), condition.y());
        }
        if (node instanceof ParallelNode parallel) {
            boolean changed = false;
            List<ParallelPath> paths = new ArrayList<>();
            for (ParallelPath path : parallel.paths()) {
                List<DesignNode> updated = insertAfter(path.nodes(), anchorId, copies);
                if (updated == null) {
                    paths.add(path);
                } else {
                    changed = true;
                    paths.add(new ParallelPath(path.id(), path.name(), updated));
                }
            }
            if (!changed) {
                return null;
            }
            return new ParallelNode(parallel.id(), parallel.name(), paths, parallel.x(), parallel.y());
        }
        return null;
    }

    /**
     * 标识分配器（ADR 0105 / 评审 OCR2 S9）：扫描目标已有与片段原有全部节点、条件、普通分支与
     * 默认分支标识，生成的 node_N / cond_N / branch_N 与默认分支标识全局避开已有与片段原标识。
     */
    private static final class IdAllocator {
        private final Set<String> used = new LinkedHashSet<>();
        private int nodeMax;
        private int conditionMax;
        private int branchMax;

        private IdAllocator(List<DesignNode> targetNodes, List<DesignNode> fragmentNodes) {
            collect(targetNodes);
            collect(fragmentNodes);
            for (String id : used) {
                scan(id);
            }
        }

        private void collect(List<DesignNode> nodes) {
            if (nodes == null) {
                return;
            }
            for (DesignNode node : nodes) {
                used.add(node.id());
                if (node instanceof ConditionNode condition) {
                    for (Branch branch : condition.branches()) {
                        used.add(branch.id());
                        collect(branch.nodes());
                    }
                    if (condition.defaultBranch() != null) {
                        used.add(condition.defaultBranch().id());
                        collect(condition.defaultBranch().nodes());
                    }
                } else if (node instanceof ParallelNode parallel) {
                    for (ParallelPath path : parallel.paths()) {
                        collect(path.nodes());
                    }
                }
            }
        }

        private void scan(String id) {
            if (id == null) {
                return;
            }
            Matcher nodeMatcher = NODE_ID.matcher(id);
            if (nodeMatcher.matches()) {
                nodeMax = Math.max(nodeMax, Integer.parseInt(nodeMatcher.group(1)));
            }
            Matcher conditionMatcher = CONDITION_ID.matcher(id);
            if (conditionMatcher.matches()) {
                conditionMax = Math.max(conditionMax, Integer.parseInt(conditionMatcher.group(1)));
            }
            Matcher branchMatcher = BRANCH_ID.matcher(id);
            if (branchMatcher.matches()) {
                branchMax = Math.max(branchMax, Integer.parseInt(branchMatcher.group(1)));
            }
        }

        private String nextNodeId() {
            String id;
            do {
                id = "node_" + (++nodeMax);
            } while (used.contains(id));
            used.add(id);
            return id;
        }

        private String nextConditionId() {
            String id;
            do {
                id = "cond_" + (++conditionMax);
            } while (used.contains(id));
            used.add(id);
            return id;
        }

        private String nextBranchId() {
            String id;
            do {
                id = "branch_" + (++branchMax);
            } while (used.contains(id));
            used.add(id);
            return id;
        }

        private String nextDefaultBranchId(String conditionId) {
            String base = conditionId + "_default";
            String id = base;
            int suffix = 2;
            while (used.contains(id)) {
                id = base + "_" + suffix++;
            }
            used.add(id);
            return id;
        }
    }
}
