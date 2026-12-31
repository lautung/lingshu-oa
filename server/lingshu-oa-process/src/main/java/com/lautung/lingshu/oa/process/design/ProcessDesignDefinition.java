package com.lautung.lingshu.oa.process.design;

import com.lautung.lingshu.oa.process.approval.ApprovalMode;
import com.lautung.lingshu.oa.process.approval.ApproverSourceType;
import com.lautung.lingshu.oa.process.approval.SelfApprovalMode;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldCatalog;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import com.lautung.lingshu.oa.process.design.condition.ConditionOperator;
import com.lautung.lingshu.oa.process.design.condition.ConditionOperatorMatcher;
import org.springframework.util.StringUtils;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 可视化流程设计定义（ADR 0091/0094）：结构化 JSON 是可视化版本的唯一编辑依据。
 *
 * <p>当前结构（version=1，向后兼容 #572 的线性审批定义）：
 * <pre>
 * {
 *   "version": 1,
 *   "nodes": [
 *     { "id": "node_1", "type": "APPROVAL", "name": "部门负责人审批",
 *       "approver": { "sourceType": "DEPT_LEADER", "targetId": null },
 *       "position": { "x": 0, "y": 0 } },
 *     { "id": "cond_1", "type": "CONDITION", "name": "金额分流",
 *       "branches": [
 *         { "id": "branch_1", "name": "超过 5000 元加审",
 *           "groups": [ { "conditions": [
 *             { "field": "amount", "operator": "GT", "value": "5000" }
 *           ] } ],
 *           "nodes": [ { "id": "node_2", "type": "APPROVAL", "name": "财务审批",
 *                        "approver": { "sourceType": "ROLE", "targetId": 7 } } ] }
 *       ],
 *       "defaultBranch": { "id": "cond_1_default", "name": "默认分支", "nodes": [] },
 *       "position": { "x": 0, "y": 100 } }
 *   ]
 * }
 * </pre>
 *
 * <p>分支按数组顺序即优先级；默认分支固定在末尾（{@code defaultBranch} 独立字段，
 * 必选且不可删除）。同一分支下条件组「组内全部满足、组间任一满足」，最多嵌套三层。
 *
 * <p>保存只拒绝结构损坏或无法解析的内容（允许暂缺审批人、空白流程、条件尚未填完）；
 * 发布要求至少一个审批节点、每个节点有可用审批人来源、每处分流有默认分支与完整条件，
 * 且字段绑定存在于条件字段目录。
 */
public final class ProcessDesignDefinition {

    public static final int SUPPORTED_VERSION = 1;
    public static final String NODE_TYPE_APPROVAL = "APPROVAL";
    public static final String NODE_TYPE_CONDITION = "CONDITION";
    public static final String NODE_TYPE_PARALLEL = "PARALLEL";
    public static final int MAX_CONDITION_DEPTH = 3;
    public static final int MIN_PARALLEL_PATHS = 2;
    public static final String NESTED_PARALLEL_MESSAGE = "不支持嵌套并行：并行节点只能位于流程顶层";
    /** 节点办理时限上限（自然小时，1 年）；缺省/空表示不限时（#603）。 */
    public static final int MAX_TIME_LIMIT_HOURS = 8760;
    /** 节点/分支名称长度上限（Unicode 码点），对齐条件判断记录表 VARCHAR(200) 列宽。 */
    public static final int MAX_NAME_LENGTH = 200;

    private static final Pattern NODE_ID = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,63}");
    private static final Set<String> FORBIDDEN_ROOT_FIELDS =
            Set.of("edges", "links", "connections");
    private static final Set<String> FORBIDDEN_CONNECTION_FIELDS = Set.of(
            "edges", "links", "connections", "next", "nextId", "nextNodeId",
            "goto", "jumpTo", "from", "to");
    private static final String FORBIDDEN_CONNECTION_MESSAGE =
            "流程设计不允许自由连线、循环或跨分支跳转";
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private ProcessDesignDefinition() {
    }

    /** 审批人配置：可视化为空时 sourceType/targetId 为 null（允许保存，发布时拒绝）。 */
    public record Approver(String sourceType, Long targetId) {
        public static final Approver EMPTY = new Approver(null, null);

        public boolean isEmpty() {
            return !StringUtils.hasText(sourceType);
        }
    }

    /**
     * 节点自审策略（#575，ADR 0092）：模式为 DENY / ALLOW / TRANSFER；TRANSFER 时带转交人
     * 用户 id。JSON 缺省视为 DENY（新节点默认禁止自审）。
     */
    public record SelfApproval(String mode, Long transferUser) {
        public static final SelfApproval DEFAULT = new SelfApproval(SelfApprovalMode.DENY.name(), null);

        public SelfApproval {
            mode = StringUtils.hasText(mode) ? mode.trim() : SelfApprovalMode.DENY.name();
        }
    }

    /** 流程设计节点：审批节点、条件分支节点或顶层并行节点（#600，不嵌套）。 */
    public sealed interface DesignNode permits Node, ConditionNode, ParallelNode {
        String id();

        String name();

        double x();

        double y();
    }

    /**
     * 审批节点（保持 #572 的构造形状与语义，并增加节点自审策略 #575、节点审批方式 #599 与
     * 可选备用审批人 #601）。{@code approvalMode} 缺省为 {@link ApprovalMode#OR}（或签，沿用旧语义）；
     * {@code backupApprover} 缺省为空（不配置备用审批人）。
     */
    public record Node(
            String id,
            String name,
            Approver approver,
            Options options,
            double x,
            double y) implements DesignNode {

        /** 审批节点可选配置（备用审批人 #601、自审策略 #575、审批方式 #599、办理时限 #603）。 */
        public record Options(
                Approver backupApprover,
                SelfApproval selfApproval,
                String approvalMode,
                Integer timeLimitHours) {

            public static final Options DEFAULT = new Options(null, null, null, null);

            public Options {
                selfApproval = selfApproval == null ? SelfApproval.DEFAULT : selfApproval;
                approvalMode = StringUtils.hasText(approvalMode)
                        ? approvalMode.trim() : ApprovalMode.OR.name();
                if (backupApprover != null && backupApprover.isEmpty()) {
                    backupApprover = null;
                }
            }
        }

        public Node {
            options = options == null ? Options.DEFAULT : options;
        }

        /** 以节点核心字段 + 可选配置链构建审批节点。 */
        public static Builder builder(String id, String name, Approver approver, double x, double y) {
            return new Builder(id, name, approver, x, y);
        }

        public static final class Builder {
            private final String id;
            private final String name;
            private final Approver approver;
            private final double x;
            private final double y;
            private Approver backupApprover;
            private SelfApproval selfApproval;
            private String approvalMode;
            private Integer timeLimitHours;

            private Builder(String id, String name, Approver approver, double x, double y) {
                this.id = id;
                this.name = name;
                this.approver = approver;
                this.x = x;
                this.y = y;
            }

            public Builder backupApprover(Approver backupApprover) {
                this.backupApprover = backupApprover;
                return this;
            }

            public Builder selfApproval(SelfApproval selfApproval) {
                this.selfApproval = selfApproval;
                return this;
            }

            public Builder approvalMode(String approvalMode) {
                this.approvalMode = approvalMode;
                return this;
            }

            public Builder timeLimitHours(Integer timeLimitHours) {
                this.timeLimitHours = timeLimitHours;
                return this;
            }

            public Node build() {
                return new Node(id, name, approver,
                        new Options(backupApprover, selfApproval, approvalMode, timeLimitHours), x, y);
            }
        }

        public Approver backupApprover() {
            return options.backupApprover();
        }

        public SelfApproval selfApproval() {
            return options.selfApproval();
        }

        public String approvalMode() {
            return options.approvalMode();
        }

        public Integer timeLimitHours() {
            return options.timeLimitHours();
        }

        /** 是否显式配置了备用审批人（组织缺员时才会启用）。 */
        public boolean hasBackupApprover() {
            return backupApprover() != null && !backupApprover().isEmpty();
        }
    }

    /** 单条判断条件：稳定字段标识 + 比较方式 + 阈值（区间用 valueTo）。 */
    public record Condition(String field, String operator, String value, String valueTo) {
        public Condition {
            field = field == null ? "" : field.trim();
            operator = operator == null ? "" : operator.trim();
            value = value == null ? "" : value.trim();
            valueTo = valueTo == null ? "" : valueTo.trim();
        }
    }

    /** 条件组：组内全部满足。 */
    public record ConditionGroup(List<Condition> conditions) {
        public ConditionGroup {
            conditions = conditions == null ? List.of() : List.copyOf(conditions);
        }
    }

    /** 条件分支：groups 中任一组成立即命中；nodes 是该分支内的子流程。 */
    public record Branch(String id, String name, List<ConditionGroup> groups, List<DesignNode> nodes) {
        public Branch {
            groups = groups == null ? List.of() : List.copyOf(groups);
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
        }
    }

    /** 默认分支：固定末尾、不可删除，不配置条件。 */
    public record DefaultBranch(String id, String name, List<DesignNode> nodes) {
        public DefaultBranch {
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
        }
    }

    /**
     * 条件分支节点：条件分支按数组顺序（优先级）排列；defaultBranch 为固定默认分支，
     * 保存结构允许暂缺（发布时报「默认分支缺失」阻断）。
     */
    public record ConditionNode(
            String id,
            String name,
            List<Branch> branches,
            DefaultBranch defaultBranch,
            double x,
            double y) implements DesignNode {
        public ConditionNode {
            branches = branches == null ? List.of() : List.copyOf(branches);
        }
    }

    /** 并行路径：同时启动的一条审批路径，路径内支持顺序、条件、或签与会签。 */
    public record ParallelPath(String id, String name, List<DesignNode> nodes) {
        public ParallelPath {
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
        }
    }

    /**
     * 并行节点（#600）：多条路径同时启动，全部路径通过后自动汇合，汇合后可继续编排公共节点。
     * 只允许出现在流程顶层，不支持并行嵌套；路径内可含审批节点（或签/会签）与条件分支。
     */
    public record ParallelNode(
            String id,
            String name,
            List<ParallelPath> paths,
            double x,
            double y) implements DesignNode {
        public ParallelNode {
            paths = paths == null ? List.of() : List.copyOf(paths);
        }
    }

    /** 并行路径归属（#600）：审批节点所在的并行节点与路径，供冻结 sidecar 与模拟投影共用。 */
    public record ParallelMembership(
            String parallelNodeId, String parallelNodeName, String pathId, String pathName) {
    }

    /** 解析后的完整设计定义。 */
    public record Definition(int version, List<DesignNode> nodes) {
        public Definition {
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
        }
    }

    /**
     * 保存侧校验并解析设计定义：JSON 可解析、version 支持、nodes 为数组、节点 id 唯一合法、
     * 类型受支持、名称非空、位置数字（如给出）。允许 nodes 为空或节点暂缺审批人/条件。
     */
    public static Definition parseForSaveModel(String json) {
        if (!StringUtils.hasText(json)) {
            throw new IllegalArgumentException("流程设计定义不能为空");
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalArgumentException("流程设计定义无法解析", e);
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("流程设计定义必须为 JSON 对象");
        }
        JsonNode version = root.get("version");
        if (version == null || !version.isNumber() || !version.isIntegralNumber()
                || version.asInt() != SUPPORTED_VERSION) {
            throw new IllegalArgumentException("不支持的流程设计定义版本");
        }
        JsonNode nodes = root.get("nodes");
        if (nodes == null || !nodes.isArray()) {
            throw new IllegalArgumentException("流程设计定义缺少 nodes 数组");
        }
        for (String forbidden : FORBIDDEN_ROOT_FIELDS) {
            JsonNode field = root.get(forbidden);
            if (field != null && !field.isNull()) {
                throw new IllegalArgumentException(FORBIDDEN_CONNECTION_MESSAGE);
            }
        }
        List<DesignNode> parsed = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (JsonNode node : nodes) {
            parsed.add(parseNode(node, seenIds, 1, true));
        }
        return new Definition(SUPPORTED_VERSION, parsed);
    }

    /**
     * 结构化定义 → 与前端 serializeDesignDefinition 同形的 JSON 文本（#609 流程片段插入用）。
     * 输出可被 {@link #parseForSaveModel(String)} 再次解析，包含节点全部配置与分支结构。
     */
    public static String serialize(Definition definition) {
        java.util.Map<String, Object> root = new java.util.LinkedHashMap<>();
        root.put("version", SUPPORTED_VERSION);
        root.put("nodes", serializeNodes(definition == null ? List.of() : definition.nodes()));
        return MAPPER.writeValueAsString(root);
    }

    private static List<Object> serializeNodes(List<DesignNode> nodes) {
        List<Object> result = new ArrayList<>();
        for (DesignNode node : nodes) {
            result.add(serializeNode(node));
        }
        return result;
    }

    private static java.util.Map<String, Object> serializeNode(DesignNode node) {
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("id", node.id());
        result.put("type", node instanceof Node ? NODE_TYPE_APPROVAL
                : node instanceof ConditionNode ? NODE_TYPE_CONDITION : NODE_TYPE_PARALLEL);
        result.put("name", node.name());
        if (node instanceof Node approval) {
            result.put("approver", serializeApprover(approval.approver()));
            if (approval.hasBackupApprover()) {
                result.put("backupApprover", serializeApprover(approval.backupApprover()));
            }
            SelfApproval selfApproval = approval.selfApproval() == null
                    ? SelfApproval.DEFAULT : approval.selfApproval();
            java.util.Map<String, Object> self = new java.util.LinkedHashMap<>();
            self.put("mode", selfApproval.mode());
            if (selfApproval.transferUser() != null) {
                self.put("transferUser", selfApproval.transferUser());
            }
            result.put("selfApproval", self);
            if (approval.approvalMode() != null && !ApprovalMode.OR.name().equals(approval.approvalMode())) {
                result.put("approvalMode", approval.approvalMode());
            }
            if (approval.timeLimitHours() != null) {
                result.put("timeLimitHours", approval.timeLimitHours());
            }
        } else if (node instanceof ConditionNode condition) {
            List<Object> branches = new ArrayList<>();
            for (Branch branch : condition.branches()) {
                java.util.Map<String, Object> branchMap = new java.util.LinkedHashMap<>();
                branchMap.put("id", branch.id());
                branchMap.put("name", branch.name());
                List<Object> groups = new ArrayList<>();
                for (ConditionGroup group : branch.groups()) {
                    List<Object> conditions = new ArrayList<>();
                    for (Condition rule : group.conditions()) {
                        java.util.Map<String, Object> conditionMap = new java.util.LinkedHashMap<>();
                        conditionMap.put("field", rule.field());
                        conditionMap.put("operator", rule.operator());
                        conditionMap.put("value", rule.value());
                        if (StringUtils.hasText(rule.valueTo())) {
                            conditionMap.put("valueTo", rule.valueTo());
                        }
                        conditions.add(conditionMap);
                    }
                    java.util.Map<String, Object> groupMap = new java.util.LinkedHashMap<>();
                    groupMap.put("conditions", conditions);
                    groups.add(groupMap);
                }
                branchMap.put("groups", groups);
                branchMap.put("nodes", serializeNodes(branch.nodes()));
                branches.add(branchMap);
            }
            result.put("branches", branches);
            if (condition.defaultBranch() == null) {
                result.put("defaultBranch", null);
            } else {
                java.util.Map<String, Object> defaultMap = new java.util.LinkedHashMap<>();
                defaultMap.put("id", condition.defaultBranch().id());
                defaultMap.put("name", condition.defaultBranch().name());
                defaultMap.put("nodes", serializeNodes(condition.defaultBranch().nodes()));
                result.put("defaultBranch", defaultMap);
            }
        } else if (node instanceof ParallelNode parallel) {
            List<Object> paths = new ArrayList<>();
            for (ParallelPath path : parallel.paths()) {
                java.util.Map<String, Object> pathMap = new java.util.LinkedHashMap<>();
                pathMap.put("id", path.id());
                pathMap.put("name", path.name());
                pathMap.put("nodes", serializeNodes(path.nodes()));
                paths.add(pathMap);
            }
            result.put("paths", paths);
        }
        java.util.Map<String, Object> position = new java.util.LinkedHashMap<>();
        position.put("x", node.x());
        position.put("y", node.y());
        result.put("position", position);
        return result;
    }

    private static java.util.Map<String, Object> serializeApprover(Approver approver) {
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        if (approver == null) {
            result.put("sourceType", "");
            return result;
        }
        result.put("sourceType", approver.sourceType() == null ? "" : approver.sourceType());
        if (approver.targetId() != null) {
            result.put("targetId", approver.targetId());
        }
        return result;
    }

    /** 兼容 #572 读取入口：返回定义中的审批节点（条件节点会递归收集，结构仍被完整校验）。 */
    public static List<Node> parseForSave(String json) {
        return approvalNodes(parseForSaveModel(json).nodes());
    }

    /**
     * 兼容 #572 发布校验入口：返回审批节点列表；条件字段目录为空时含字段绑定的条件会被拒绝。
     */
    public static List<Node> requirePublishable(String json) {
        return approvalNodes(requirePublishable(json, List.of()).nodes());
    }

    /**
     * 发布侧校验：先过保存结构，再要求至少一个审批节点、每个节点审批人来源完整、
     * 每处分流有默认分支与完整条件且字段绑定存在于条件字段目录。
     */
    public static Definition requirePublishable(String json, List<ConditionFieldDefinition> catalog) {
        Definition definition = parseForSaveModel(json);
        List<ConditionFieldDefinition> effectiveCatalog = catalog == null ? List.of() : catalog;
        List<Node> approvals = approvalNodes(definition.nodes());
        if (approvals.isEmpty()) {
            throw new IllegalArgumentException("流程至少需要一个审批节点");
        }
        for (Node node : approvals) {
            validateApprover(node);
        }
        validateConditionNodes(definition.nodes(), effectiveCatalog, 1);
        for (ConditionReachability.Finding finding
                : ConditionReachability.blockingFindings(definition, effectiveCatalog)) {
            throw new IllegalArgumentException(finding.message());
        }
        validateApprovalPaths(definition.nodes());
        return definition;
    }

    /** 任一路径从发起到结束都没有审批节点即阻断发布，并定位到造成空路径的条件分支。 */
    private static void validateApprovalPaths(List<DesignNode> nodes) {
        if (nodes.isEmpty()) {
            return;
        }
        ApprovalPathProbe probe = probeApprovalFreePath(nodes);
        if (probe.approvalFree()) {
            String location = StringUtils.hasText(probe.locator()) ? "：" + probe.locator() : "";
            throw new IllegalArgumentException("存在从发起到结束没有审批节点的路径" + location);
        }
    }

    /** 无审批路径定位（#582）：发布检查清单用同一探针带 nodeId/branchId 定位。 */
    public record ApprovalPathProblem(String nodeId, String branchId, String message) {
    }

    /** 若存在从发起到结束没有任何审批节点的路径，返回定位与文案；否则返回空。 */
    public static java.util.Optional<ApprovalPathProblem> approvalFreePath(Definition definition) {
        if (definition == null || definition.nodes().isEmpty()) {
            return java.util.Optional.empty();
        }
        ApprovalPathProbe probe = probeApprovalFreePath(definition.nodes());
        if (!probe.approvalFree()) {
            return java.util.Optional.empty();
        }
        String location = StringUtils.hasText(probe.locator()) ? "：" + probe.locator() : "";
        return java.util.Optional.of(new ApprovalPathProblem(
                probe.nodeId(), probe.branchId(), "存在从发起到结束没有审批节点的路径" + location));
    }

    private record ApprovalPathProbe(boolean approvalFree, String locator, String nodeId, String branchId) {
        private static ApprovalPathProbe hasApproval() {
            return new ApprovalPathProbe(false, null, null, null);
        }

        private static ApprovalPathProbe free() {
            return new ApprovalPathProbe(true, null, null, null);
        }
    }

    private static ApprovalPathProbe probeApprovalFreePath(List<DesignNode> nodes) {
        for (int index = 0; index < nodes.size(); index++) {
            DesignNode node = nodes.get(index);
            if (node instanceof Node) {
                return ApprovalPathProbe.hasApproval();
            }
            if (node instanceof ParallelNode parallel) {
                List<DesignNode> tail = nodes.subList(index + 1, nodes.size());
                ApprovalPathProbe tailProbe = probeApprovalFreePath(tail);
                // 评审 5107757318：并行后的公共尾段有审批则所有执行都经过它，直接短路。
                if (!tailProbe.approvalFree()) {
                    return ApprovalPathProbe.hasApproval();
                }
                if (parallel.paths().isEmpty()) {
                    return new ApprovalPathProbe(true,
                            "并行节点[" + nodeLabel(parallel) + "]",
                            parallel.id(), null);
                }
                // 并行路径同时执行（合取语义）：仅当所有路径都无审批时才存在无审批路径；
                // 任一执行路径含审批即整体必有审批（定位取首条无审批路径）。
                ApprovalPathProbe firstFreeProbe = null;
                ParallelPath firstFreePath = null;
                for (ParallelPath path : parallel.paths()) {
                    ApprovalPathProbe pathProbe = probeApprovalFreePath(path.nodes());
                    if (!pathProbe.approvalFree()) {
                        return ApprovalPathProbe.hasApproval();
                    }
                    if (firstFreeProbe == null) {
                        firstFreeProbe = pathProbe;
                        firstFreePath = path;
                    }
                }
                return combineParallelLocator(parallel, firstFreePath, firstFreeProbe, tailProbe);
            }
            ConditionNode condition = (ConditionNode) node;
            List<DesignNode> tail = nodes.subList(index + 1, nodes.size());
            ApprovalPathProbe tailProbe = probeApprovalFreePath(tail);
            if (!tailProbe.approvalFree()) {
                return ApprovalPathProbe.hasApproval();
            }
            for (Branch branch : condition.branches()) {
                ApprovalPathProbe branchProbe = probeApprovalFreePath(branch.nodes());
                if (branchProbe.approvalFree()) {
                    return combineLocator(
                            condition, branch.name(), branch.id(), branchProbe, tailProbe);
                }
            }
            if (condition.defaultBranch() != null) {
                ApprovalPathProbe defaultProbe =
                        probeApprovalFreePath(condition.defaultBranch().nodes());
                if (defaultProbe.approvalFree()) {
                    return combineLocator(
                            condition,
                            condition.defaultBranch().name(),
                            condition.defaultBranch().id(),
                            defaultProbe,
                            tailProbe);
                }
            }
            return ApprovalPathProbe.hasApproval();
        }
        return ApprovalPathProbe.free();
    }

    private static String nodeLabel(DesignNode node) {
        return StringUtils.hasText(node.name()) ? node.name() : node.id();
    }

    private static ApprovalPathProbe combineParallelLocator(
            ParallelNode parallel,
            ParallelPath path,
            ApprovalPathProbe pathProbe,
            ApprovalPathProbe tailProbe) {
        if (StringUtils.hasText(pathProbe.locator())) {
            return pathProbe;
        }
        if (StringUtils.hasText(tailProbe.locator())) {
            return tailProbe;
        }
        String pathLabel = StringUtils.hasText(path.name()) ? path.name() : path.id();
        return new ApprovalPathProbe(true,
                "并行节点[" + nodeLabel(parallel) + "]的路径[" + pathLabel + "]",
                parallel.id(), path.id());
    }

    private static ApprovalPathProbe combineLocator(
            ConditionNode condition,
            String branchName,
            String branchId,
            ApprovalPathProbe branchProbe,
            ApprovalPathProbe tailProbe) {
        if (StringUtils.hasText(branchProbe.locator())) {
            return branchProbe;
        }
        if (StringUtils.hasText(tailProbe.locator())) {
            return tailProbe;
        }
        String nodeLabel = StringUtils.hasText(condition.name()) ? condition.name() : condition.id();
        String branchLabel = StringUtils.hasText(branchName) ? branchName : branchId;
        return new ApprovalPathProbe(true,
                "条件分支节点[" + nodeLabel + "]的分支[" + branchLabel + "]",
                condition.id(), branchId);
    }

    /** 审批节点审批人来源与自审策略完整性校验（发布与只读模拟共用同一文案）。 */
    public static void validateApprover(Node node) {
        if (node.approver() == null || node.approver().isEmpty()) {
            throw new IllegalArgumentException("审批节点[" + node.name() + "]缺少审批人来源");
        }
        ApproverSourceType sourceType = ApproverSourceType.of(node.approver().sourceType());
        if (sourceType == null) {
            throw new IllegalArgumentException("审批节点[" + node.name() + "]的审批人来源无效");
        }
        if (sourceType.requiresTarget() && node.approver().targetId() == null) {
            throw new IllegalArgumentException("审批节点[" + node.name() + "]缺少"
                    + sourceType.label() + "目标");
        }
        if (sourceType.isDeptLeaderSource() && node.approver().targetId() != null) {
            throw new IllegalArgumentException(deptLeaderTargetMessage(sourceType));
        }
        SelfApproval selfApproval = node.selfApproval() == null ? SelfApproval.DEFAULT : node.selfApproval();
        SelfApprovalMode mode = SelfApprovalMode.of(selfApproval.mode());
        if (mode == null) {
            throw new IllegalArgumentException("审批节点[" + node.name() + "]的自审策略无效");
        }
        if (mode == SelfApprovalMode.TRANSFER && selfApproval.transferUser() == null) {
            throw new IllegalArgumentException("审批节点[" + node.name() + "]缺少转交人");
        }
        if (ApprovalMode.of(node.approvalMode()) == null) {
            throw new IllegalArgumentException("审批节点[" + node.name() + "]的审批方式无效");
        }
        validateTimeLimit(node);
        if (node.hasBackupApprover()) {
            Approver backup = node.backupApprover();
            ApproverSourceType backupType = ApproverSourceType.of(backup.sourceType());
            if (backupType == null) {
                throw new IllegalArgumentException("审批节点[" + node.name() + "]的备用审批人来源无效");
            }
            if (backupType.requiresTarget() && backup.targetId() == null) {
                throw new IllegalArgumentException("审批节点[" + node.name() + "]的备用审批人缺少"
                        + backupType.label() + "目标");
            }
            if (backupType.isDeptLeaderSource() && backup.targetId() != null) {
                throw new IllegalArgumentException("审批节点[" + node.name() + "]的"
                        + deptLeaderTargetMessage(backupType, true));
            }
        }
    }

    /**
     * 节点办理时限校验（#603）：缺省不限时；配置时必须是 1..{@value #MAX_TIME_LIMIT_HOURS}
     * 的自然小时整数。保存侧解析与发布/模拟侧校验共用同一文案。
     */
    private static void validateTimeLimit(Node node) {
        Integer hours = node.timeLimitHours();
        if (hours != null && (hours <= 0 || hours > MAX_TIME_LIMIT_HOURS)) {
            throw new IllegalArgumentException("审批节点[" + node.name() + "]的办理时限无效");
        }
    }

    private static void validateConditionNodes(
            List<DesignNode> nodes, List<ConditionFieldDefinition> catalog, int depth) {
        for (DesignNode node : nodes) {
            if (node instanceof ParallelNode parallel) {
                validateParallelNode(parallel, catalog);
                for (ParallelPath path : parallel.paths()) {
                    validateConditionNodes(path.nodes(), catalog, 1);
                }
            } else if (node instanceof ConditionNode conditionNode) {
                validateConditionNode(conditionNode, catalog, depth);
                for (Branch branch : conditionNode.branches()) {
                    validateConditionNodes(branch.nodes(), catalog, depth + 1);
                }
                if (conditionNode.defaultBranch() != null) {
                    validateConditionNodes(conditionNode.defaultBranch().nodes(), catalog, depth + 1);
                }
            }
        }
    }

    /** 并行节点发布结构校验（#600）：至少两条路径、路径有名称且每条路径都含审批节点。 */
    private static void validateParallelNode(
            ParallelNode node, List<ConditionFieldDefinition> catalog) {
        String nodeLabel = node.name();
        if (node.paths().size() < MIN_PARALLEL_PATHS) {
            throw new IllegalArgumentException("并行节点[" + nodeLabel + "]至少需要两条路径");
        }
        for (ParallelPath path : node.paths()) {
            if (!StringUtils.hasText(path.name())) {
                throw new IllegalArgumentException("并行路径名称不能为空");
            }
            if (approvalNodes(path.nodes()).isEmpty()) {
                throw new IllegalArgumentException(
                        "并行节点[" + nodeLabel + "]的路径[" + path.name() + "]缺少审批节点");
            }
        }
    }

    private static void validateConditionNode(
            ConditionNode node, List<ConditionFieldDefinition> catalog, int depth) {
        if (depth > MAX_CONDITION_DEPTH) {
            throw new IllegalArgumentException("条件分支最多嵌套三层");
        }
        String nodeLabel = node.name();
        if (node.defaultBranch() == null) {
            throw new IllegalArgumentException("条件分支节点[" + nodeLabel + "]缺少默认分支");
        }
        if (node.branches().isEmpty()) {
            throw new IllegalArgumentException("条件分支节点[" + nodeLabel + "]缺少条件分支");
        }
        for (Branch branch : node.branches()) {
            String branchLabel = StringUtils.hasText(branch.name()) ? branch.name() : branch.id();
            if (!StringUtils.hasText(branch.name())) {
                throw new IllegalArgumentException("条件分支[" + branchLabel + "]名称不能为空");
            }
            if (branch.groups().isEmpty()) {
                throw new IllegalArgumentException("条件分支[" + branchLabel + "]缺少条件组");
            }
            for (ConditionGroup group : branch.groups()) {
                if (group.conditions().isEmpty()) {
                    throw new IllegalArgumentException("条件分支[" + branchLabel + "]缺少判断条件");
                }
                for (Condition condition : group.conditions()) {
                    validateCondition(branchLabel, condition, catalog);
                }
            }
        }
    }

    private static void validateCondition(
            String branchLabel, Condition condition, List<ConditionFieldDefinition> catalog) {
        if (!StringUtils.hasText(condition.field())) {
            throw new IllegalArgumentException("条件分支[" + branchLabel + "]缺少条件字段");
        }
        ConditionFieldDefinition field = ConditionFieldCatalog.find(catalog, condition.field());
        if (field == null) {
            throw new IllegalArgumentException("条件字段[" + condition.field() + "]不存在");
        }
        if (!StringUtils.hasText(condition.operator())) {
            throw new IllegalArgumentException("条件分支[" + branchLabel + "]缺少比较方式");
        }
        ConditionOperator operator = field.parseOperator(condition.operator());
        if (operator == null) {
            throw new IllegalArgumentException("条件字段[" + field.displayName() + "]的比较方式无效");
        }
        ConditionFieldType type = field.type();
        if (type.numeric()) {
            validateNumericCondition(branchLabel, condition, field, operator);
            return;
        }
        switch (type) {
            case USER, DEPT -> validateMembershipCondition(branchLabel, condition, field);
            case OPTION -> validateOptionCondition(branchLabel, condition, field, operator);
            case MULTI_OPTION -> requireOptionThreshold(branchLabel, field, condition.value());
            case BOOLEAN -> {
                // 「是/否」不需要阈值。
            }
            case DATE -> validateDateCondition(branchLabel, condition, field, operator);
            case TEXT -> {
                if (operator != ConditionOperator.IS_EMPTY) {
                    requireThreshold(branchLabel, condition.value());
                }
            }
            default -> throw new IllegalArgumentException(
                    "条件字段[" + field.displayName() + "]的比较方式无效");
        }
    }

    private static void validateNumericCondition(
            String branchLabel, Condition condition, ConditionFieldDefinition field,
            ConditionOperator operator) {
        requireThreshold(branchLabel, condition.value());
        BigDecimal lower = decimal(condition.value(), "条件字段[" + field.displayName() + "]判断阈值无效");
        if (operator == ConditionOperator.BETWEEN) {
            requireUpper(branchLabel, condition.valueTo());
            BigDecimal upper = decimal(condition.valueTo(),
                    "条件字段[" + field.displayName() + "]区间上限无效");
            if (lower.compareTo(upper) > 0) {
                throw new IllegalArgumentException(
                        "条件字段[" + field.displayName() + "]区间下限不能大于上限");
            }
        }
    }

    private static void validateMembershipCondition(
            String branchLabel, Condition condition, ConditionFieldDefinition field) {
        requireThreshold(branchLabel, condition.value());
        boolean any = false;
        for (String token : condition.value().trim().split("[\\s,，;；]+")) {
            if (!StringUtils.hasText(token)) {
                continue;
            }
            any = true;
            try {
                if (Long.parseLong(token.trim()) <= 0) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException invalid) {
                throw new IllegalArgumentException(
                        "条件字段[" + field.displayName() + "]判断阈值无效");
            }
        }
        if (!any) {
            throw new IllegalArgumentException("条件分支[" + branchLabel + "]缺少判断阈值");
        }
    }

    private static void validateOptionCondition(
            String branchLabel, Condition condition, ConditionFieldDefinition field,
            ConditionOperator operator) {
        if (operator == ConditionOperator.ONE_OF) {
            requireOptionThreshold(branchLabel, field, condition.value());
            return;
        }
        requireThreshold(branchLabel, condition.value());
    }

    private static void validateDateCondition(
            String branchLabel, Condition condition, ConditionFieldDefinition field,
            ConditionOperator operator) {
        requireThreshold(branchLabel, condition.value());
        LocalDate lower = date(condition.value(),
                "条件字段[" + field.displayName() + "]判断阈值无效");
        if (operator == ConditionOperator.BETWEEN) {
            requireUpper(branchLabel, condition.valueTo());
            LocalDate upper = date(condition.valueTo(),
                    "条件字段[" + field.displayName() + "]区间上限无效");
            if (lower.isAfter(upper)) {
                throw new IllegalArgumentException(
                        "条件字段[" + field.displayName() + "]区间下限不能大于上限");
            }
        }
    }

    private static void requireThreshold(String branchLabel, String value) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException("条件分支[" + branchLabel + "]缺少判断阈值");
        }
    }

    private static void requireOptionThreshold(
            String branchLabel, ConditionFieldDefinition field, String value) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException("条件分支[" + branchLabel + "]缺少判断阈值");
        }
        Set<String> tokens;
        try {
            tokens = ConditionOperatorMatcher.optionTokens(value);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException(
                    "条件字段[" + field.displayName() + "]判断阈值无效");
        }
        if (tokens.isEmpty()) {
            throw new IllegalArgumentException("条件分支[" + branchLabel + "]缺少判断阈值");
        }
    }

    private static void requireUpper(String branchLabel, String valueTo) {
        if (!StringUtils.hasText(valueTo)) {
            throw new IllegalArgumentException("条件分支[" + branchLabel + "]缺少区间上限");
        }
    }

    private static BigDecimal decimal(String text, String message) {
        try {
            BigDecimal decimal = new BigDecimal(text.trim());
            if (!ConditionOperatorMatcher.fitsPlainNumber(decimal)) {
                throw new NumberFormatException();
            }
            return decimal;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(message);
        }
    }

    private static LocalDate date(String text, String message) {
        try {
            return LocalDate.parse(text.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(message);
        }
    }

    private static DesignNode parseNode(
            JsonNode node, Set<String> seenIds, int depth, boolean allowParallel) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("审批节点必须为 JSON 对象");
        }
        for (String forbidden : FORBIDDEN_CONNECTION_FIELDS) {
            JsonNode field = node.get(forbidden);
            if (field != null && !field.isNull()) {
                throw new IllegalArgumentException(FORBIDDEN_CONNECTION_MESSAGE);
            }
        }
        String id = parseNodeId(node);
        if (!seenIds.add(id)) {
            throw new IllegalArgumentException("审批节点标识重复：" + id);
        }
        JsonNode typeNode = node.get("type");
        if (typeNode == null || !typeNode.isString()) {
            throw new IllegalArgumentException("不支持的节点类型");
        }
        String type = typeNode.asText();
        if (NODE_TYPE_APPROVAL.equals(type)) {
            return parseApprovalNode(node, id);
        }
        if (NODE_TYPE_CONDITION.equals(type)) {
            return parseConditionNode(node, id, seenIds, depth);
        }
        if (NODE_TYPE_PARALLEL.equals(type)) {
            if (!allowParallel) {
                throw new IllegalArgumentException(NESTED_PARALLEL_MESSAGE);
            }
            return parseParallelNode(node, id, seenIds);
        }
        throw new IllegalArgumentException("不支持的节点类型");
    }

    /** 顶层并行节点：路径内支持审批与条件节点，不允许再嵌套并行。 */
    private static ParallelNode parseParallelNode(
            JsonNode node, String id, Set<String> seenNodeIds) {
        String name = parseNodeName(node, "并行节点");
        JsonNode pathsNode = node.get("paths");
        List<ParallelPath> paths = new ArrayList<>();
        Set<String> seenPathIds = new HashSet<>();
        if (pathsNode != null && !pathsNode.isNull()) {
            if (!pathsNode.isArray()) {
                throw new IllegalArgumentException("并行节点[" + name + "]的路径配置无效");
            }
            for (JsonNode pathNode : pathsNode) {
                if (pathNode == null || !pathNode.isObject()) {
                    throw new IllegalArgumentException("并行节点[" + name + "]的路径配置无效");
                }
                String pathId = parseBranchId(pathNode.get("id"), "并行路径标识");
                if (!seenPathIds.add(pathId)) {
                    throw new IllegalArgumentException("并行路径标识重复：" + pathId);
                }
                String pathName = branchName(pathNode,
                        "并行节点[" + name + "]的路径[" + pathId + "]");
                List<DesignNode> nodes = parseChildNodes(
                        pathNode.get("nodes"), seenNodeIds, 1, false, "并行路径[" + pathId + "]");
                paths.add(new ParallelPath(pathId, pathName, nodes));
            }
        }
        double[] position = parsePosition(node.get("position"), name, "并行节点");
        return new ParallelNode(id, name, paths, position[0], position[1]);
    }

    private static String parseNodeId(JsonNode node) {
        JsonNode idNode = node.get("id");
        if (idNode == null || !idNode.isString() || !StringUtils.hasText(idNode.asText())) {
            throw new IllegalArgumentException("审批节点标识不能为空");
        }
        String id = idNode.asText().trim();
        if (!NODE_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("审批节点标识无效");
        }
        return id;
    }

    private static String parseNodeName(JsonNode node, String label) {
        JsonNode nameNode = node.get("name");
        if (nameNode == null || !nameNode.isString() || !StringUtils.hasText(nameNode.asText())) {
            throw new IllegalArgumentException(label + "名称不能为空");
        }
        String name = nameNode.asText();
        requireNameLength(name, label);
        return name;
    }

    private static void requireNameLength(String name, String context) {
        if (name != null && name.codePointCount(0, name.length()) > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException(context + "名称过长（最多 " + MAX_NAME_LENGTH + " 个字符）");
        }
    }

    private static Node parseApprovalNode(JsonNode node, String id) {
        String name = parseNodeName(node, "审批节点");
        Approver approver = parseApprover(node.get("approver"), name, false);
        Approver backupApprover = parseBackupApprover(node.get("backupApprover"), name);
        SelfApproval selfApproval = parseSelfApproval(node.get("selfApproval"), name);
        String approvalMode = parseApprovalMode(node.get("approvalMode"), name);
        Integer timeLimitHours = parseTimeLimitHours(node.get("timeLimitHours"), name);
        double[] position = parsePosition(node.get("position"), name, "审批节点");
        return Node.builder(id, name, approver, position[0], position[1])
                .backupApprover(backupApprover)
                .selfApproval(selfApproval)
                .approvalMode(approvalMode)
                .timeLimitHours(timeLimitHours)
                .build();
    }

    /** 可选办理时限（#603）：缺省/空表示不限时；显式给出时必须是 1..上限 的自然小时整数。 */
    private static Integer parseTimeLimitHours(JsonNode node, String nodeName) {
        if (node == null || node.isNull()) {
            return null;
        }
        Long parsed = integralValue(node, "审批节点[" + nodeName + "]的办理时限无效");
        if (parsed == null || parsed <= 0 || parsed > MAX_TIME_LIMIT_HOURS) {
            throw new IllegalArgumentException("审批节点[" + nodeName + "]的办理时限无效");
        }
        return parsed.intValue();
    }

    /** 可选备用审批人：缺省/空对象表示不配置；结构损坏或来源无效在保存侧即拒绝。 */
    private static Approver parseBackupApprover(JsonNode node, String nodeName) {
        if (node == null || node.isNull()) {
            return null;
        }
        Approver parsed = parseApprover(node, nodeName, true);
        return parsed.isEmpty() ? null : parsed;
    }

    /** 节点审批方式：缺省为或签；显式给出时只认 OR / COUNTERSIGN。 */
    private static String parseApprovalMode(JsonNode node, String nodeName) {
        if (node == null || node.isNull()) {
            return ApprovalMode.OR.name();
        }
        if (!node.isString()) {
            throw new IllegalArgumentException("审批节点[" + nodeName + "]的审批方式无效");
        }
        ApprovalMode mode = ApprovalMode.of(node.asText().trim());
        if (mode == null) {
            throw new IllegalArgumentException("审批节点[" + nodeName + "]的审批方式无效");
        }
        return mode.name();
    }

    /** 节点自审策略：缺省为 DENY；结构损坏或模式无效在保存侧即拒绝，转交人缺省允许保存。 */
    private static SelfApproval parseSelfApproval(JsonNode node, String nodeName) {
        if (node == null || node.isNull()) {
            return SelfApproval.DEFAULT;
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException("审批节点[" + nodeName + "]的自审策略无效");
        }
        JsonNode modeNode = node.get("mode");
        if (modeNode == null || modeNode.isNull()) {
            return SelfApproval.DEFAULT;
        }
        if (!modeNode.isString()) {
            throw new IllegalArgumentException("审批节点[" + nodeName + "]的自审策略无效");
        }
        String mode = modeNode.asText().trim();
        SelfApprovalMode parsedMode = SelfApprovalMode.of(mode);
        if (parsedMode == null) {
            throw new IllegalArgumentException("审批节点[" + nodeName + "]的自审策略无效");
        }
        Long transferUser = null;
        JsonNode transferNode = node.get("transferUser");
        if (transferNode != null && !transferNode.isNull()) {
            transferUser = integralValue(transferNode, "审批节点[" + nodeName + "]的转交人无效");
            if (transferUser == null || transferUser <= 0) {
                throw new IllegalArgumentException("审批节点[" + nodeName + "]的转交人无效");
            }
        }
        if (parsedMode != SelfApprovalMode.TRANSFER) {
            transferUser = null;
        }
        return new SelfApproval(parsedMode.name(), transferUser);
    }

    private static ConditionNode parseConditionNode(
            JsonNode node, String id, Set<String> seenIds, int depth) {
        if (depth > MAX_CONDITION_DEPTH) {
            throw new IllegalArgumentException("条件分支最多嵌套三层");
        }
        String name = parseNodeName(node, "条件分支节点");
        JsonNode branchesNode = node.get("branches");
        List<Branch> branches = new ArrayList<>();
        Set<String> seenBranchIds = new HashSet<>();
        if (branchesNode != null && !branchesNode.isNull()) {
            if (!branchesNode.isArray()) {
                throw new IllegalArgumentException("条件分支节点[" + name + "]的分支配置无效");
            }
            for (JsonNode branchNode : branchesNode) {
                branches.add(parseBranch(branchNode, name, seenIds, seenBranchIds, depth));
            }
        }
        DefaultBranch defaultBranch = parseDefaultBranch(node.get("defaultBranch"), name, seenIds, depth);
        if (defaultBranch != null && seenBranchIds.contains(defaultBranch.id())) {
            throw new IllegalArgumentException("条件分支标识重复：" + defaultBranch.id());
        }
        double[] position = parsePosition(node.get("position"), name, "条件分支节点");
        return new ConditionNode(id, name, branches, defaultBranch, position[0], position[1]);
    }

    private static Branch parseBranch(
            JsonNode branchNode,
            String conditionName,
            Set<String> seenNodeIds,
            Set<String> seenBranchIds,
            int depth) {
        if (branchNode == null || !branchNode.isObject()) {
            throw new IllegalArgumentException("条件分支节点[" + conditionName + "]的分支配置无效");
        }
        String branchId = parseBranchId(branchNode.get("id"), "条件分支标识");
        if (!seenBranchIds.add(branchId)) {
            throw new IllegalArgumentException("条件分支标识重复：" + branchId);
        }
        String branchName = branchName(branchNode,
                "条件分支节点[" + conditionName + "]的分支[" + branchId + "]");
        List<ConditionGroup> groups = parseGroups(branchNode.get("groups"), branchId);
        List<DesignNode> nodes = parseChildNodes(
                branchNode.get("nodes"), seenNodeIds, depth + 1, false, "条件分支[" + branchId + "]");
        return new Branch(branchId, branchName, groups, nodes);
    }

    private static DefaultBranch parseDefaultBranch(
            JsonNode defaultNode, String conditionName, Set<String> seenNodeIds, int depth) {
        if (defaultNode == null || defaultNode.isNull()) {
            return null;
        }
        if (!defaultNode.isObject()) {
            throw new IllegalArgumentException("条件分支节点[" + conditionName + "]的默认分支配置无效");
        }
        String branchId = parseBranchId(defaultNode.get("id"), "默认分支标识");
        String branchName = branchName(defaultNode,
                "条件分支节点[" + conditionName + "]的默认分支[" + branchId + "]");
        List<DesignNode> nodes = parseChildNodes(
                defaultNode.get("nodes"), seenNodeIds, depth + 1, false, "默认分支[" + branchId + "]");
        return new DefaultBranch(branchId, branchName, nodes);
    }

    private static String parseBranchId(JsonNode idNode, String label) {
        if (idNode == null || !idNode.isString() || !StringUtils.hasText(idNode.asText())) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        String id = idNode.asText().trim();
        if (!NODE_ID.matcher(id).matches()) {
            throw new IllegalArgumentException(label + "无效");
        }
        return id;
    }

    private static String branchName(JsonNode node, String context) {
        JsonNode nameNode = node.get("name");
        if (nameNode == null || nameNode.isNull()) {
            return "";
        }
        if (!nameNode.isString()) {
            throw new IllegalArgumentException("条件分支名称无效");
        }
        String name = nameNode.asText();
        requireNameLength(name, context);
        return name;
    }

    private static List<ConditionGroup> parseGroups(JsonNode groupsNode, String branchId) {
        if (groupsNode == null || groupsNode.isNull()) {
            return List.of();
        }
        if (!groupsNode.isArray()) {
            throw new IllegalArgumentException("条件分支[" + branchId + "]的条件组无效");
        }
        List<ConditionGroup> groups = new ArrayList<>();
        for (JsonNode groupNode : groupsNode) {
            if (groupNode == null || !groupNode.isObject()) {
                throw new IllegalArgumentException("条件分支[" + branchId + "]的条件组无效");
            }
            JsonNode conditionsNode = groupNode.get("conditions");
            List<Condition> conditions = new ArrayList<>();
            if (conditionsNode != null && !conditionsNode.isNull()) {
                if (!conditionsNode.isArray()) {
                    throw new IllegalArgumentException("条件分支[" + branchId + "]的判断条件无效");
                }
                for (JsonNode conditionNode : conditionsNode) {
                    conditions.add(parseCondition(conditionNode));
                }
            }
            groups.add(new ConditionGroup(conditions));
        }
        return groups;
    }

    private static Condition parseCondition(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("条件判断必须为 JSON 对象");
        }
        String field = optionalText(node.get("field"));
        String operator = optionalText(node.get("operator"));
        String value = conditionValue(node.get("value"));
        String valueTo = conditionValue(node.get("valueTo"));
        return new Condition(field, operator, value, valueTo);
    }

    private static String optionalText(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        if (!node.isString()) {
            throw new IllegalArgumentException("条件判断内容无效");
        }
        return node.asText();
    }

    private static String conditionValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        if (node.isString() || node.isNumber() || node.isBoolean()) {
            return node.asText();
        }
        throw new IllegalArgumentException("条件判断值无效");
    }

    private static List<DesignNode> parseChildNodes(
            JsonNode nodesNode, Set<String> seenNodeIds, int depth, boolean allowParallel, String label) {
        if (nodesNode == null || nodesNode.isNull()) {
            return List.of();
        }
        if (!nodesNode.isArray()) {
            throw new IllegalArgumentException(label + "的节点配置无效");
        }
        List<DesignNode> nodes = new ArrayList<>();
        for (JsonNode child : nodesNode) {
            nodes.add(parseNode(child, seenNodeIds, depth, allowParallel));
        }
        return nodes;
    }

    private static Approver parseApprover(JsonNode node, String nodeName, boolean backup) {
        String label = backup ? "备用审批人" : "审批人";
        if (node == null || node.isNull()) {
            return Approver.EMPTY;
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException("审批节点[" + nodeName + "]的" + label + "配置无效");
        }
        JsonNode sourceNode = node.get("sourceType");
        String sourceType = null;
        if (sourceNode != null && !sourceNode.isNull()) {
            if (!sourceNode.isString()) {
                throw new IllegalArgumentException("审批节点[" + nodeName + "]的" + label + "来源无效");
            }
            String text = sourceNode.asText().trim();
            if (StringUtils.hasText(text)) {
                if (ApproverSourceType.of(text) == null) {
                    throw new IllegalArgumentException("审批节点[" + nodeName + "]的" + label + "来源无效");
                }
                sourceType = text;
            }
        }
        Long targetId = null;
        JsonNode targetNode = node.get("targetId");
        if (targetNode != null && !targetNode.isNull()) {
            targetId = integralValue(targetNode, "审批节点[" + nodeName + "]的" + label + "目标无效");
            if (targetId != null && targetId <= 0) {
                throw new IllegalArgumentException("审批节点[" + nodeName + "]的" + label + "目标无效");
            }
        }
        if (sourceType == null && targetId != null) {
            throw new IllegalArgumentException("审批节点[" + nodeName + "]缺少" + label + "来源");
        }
        if (sourceType != null && targetId != null) {
            ApproverSourceType source = ApproverSourceType.of(sourceType);
            if (source != null && source.isDeptLeaderSource()) {
                String message = deptLeaderTargetMessage(source, backup);
                throw new IllegalArgumentException(
                        backup ? "审批节点[" + nodeName + "]的" + message : message);
            }
        }
        return new Approver(sourceType, targetId);
    }

    /** 部门负责人来源（含调岗原/目标部门负责人）不指定目标，按单据组织解析。 */
    private static String deptLeaderTargetMessage(ApproverSourceType sourceType) {
        return deptLeaderTargetMessage(sourceType, false);
    }

    private static String deptLeaderTargetMessage(ApproverSourceType sourceType, boolean backup) {
        String prefix = backup ? "备用审批人：" : "";
        return switch (sourceType) {
            case DEPT_LEADER -> prefix + "部门负责人来源按发起人所在部门解析，不指定目标";
            case OLD_DEPT_LEADER -> prefix + "原部门负责人来源按员工原部门解析，不指定目标";
            case NEW_DEPT_LEADER -> prefix + "目标部门负责人来源按目标部门解析，不指定目标";
            default -> prefix + sourceType.label() + "来源不指定目标";
        };
    }

    private static double[] parsePosition(JsonNode position, String nodeName, String label) {
        double x = 0;
        double y = 0;
        if (position != null && !position.isNull()) {
            if (!position.isObject()) {
                throw new IllegalArgumentException(label + "[" + nodeName + "]的位置信息无效");
            }
            x = coordinate(position.get("x"), nodeName, label);
            y = coordinate(position.get("y"), nodeName, label);
        }
        return new double[]{x, y};
    }

    private static double coordinate(JsonNode node, String nodeName, String label) {
        if (node == null || node.isNull()) {
            return 0;
        }
        if (!node.isNumber()) {
            throw new IllegalArgumentException(label + "[" + nodeName + "]的位置信息无效");
        }
        return node.asDouble();
    }

    private static Long integralValue(JsonNode node, String message) {
        if (node.isNumber()) {
            if (!node.isIntegralNumber()) {
                throw new IllegalArgumentException(message);
            }
            return node.asLong();
        }
        if (node.isString()) {
            String text = node.asText().trim();
            if (text.matches("\\d+")) {
                try {
                    return Long.parseLong(text);
                } catch (NumberFormatException ignored) {
                    throw new IllegalArgumentException(message);
                }
            }
        }
        throw new IllegalArgumentException(message);
    }

    /** 递归收集全部审批节点（文档顺序，分支按优先级在前、默认分支在后）。 */
    public static List<Node> approvalNodes(List<DesignNode> nodes) {
        List<Node> approvals = new ArrayList<>();
        collectApprovals(nodes, approvals);
        return approvals;
    }

    private static void collectApprovals(List<DesignNode> nodes, List<Node> approvals) {
        if (nodes == null) {
            return;
        }
        for (DesignNode node : nodes) {
            if (node instanceof Node approval) {
                approvals.add(approval);
            } else if (node instanceof ConditionNode condition) {
                for (Branch branch : condition.branches()) {
                    collectApprovals(branch.nodes(), approvals);
                }
                if (condition.defaultBranch() != null) {
                    collectApprovals(condition.defaultBranch().nodes(), approvals);
                }
            } else if (node instanceof ParallelNode parallel) {
                for (ParallelPath path : parallel.paths()) {
                    collectApprovals(path.nodes(), approvals);
                }
            }
        }
    }

    /** 审批节点 → 所属并行节点与路径（#600）：供冻结 sidecar 节点名称与模拟投影共用。 */
    public static java.util.Map<String, ParallelMembership> parallelMemberships(Definition definition) {
        java.util.Map<String, ParallelMembership> memberships = new java.util.LinkedHashMap<>();
        if (definition != null) {
            collectParallelMemberships(definition.nodes(), memberships);
        }
        return memberships;
    }

    private static void collectParallelMemberships(
            List<DesignNode> nodes, java.util.Map<String, ParallelMembership> memberships) {
        if (nodes == null) {
            return;
        }
        for (DesignNode node : nodes) {
            if (node instanceof ConditionNode condition) {
                for (Branch branch : condition.branches()) {
                    collectParallelMemberships(branch.nodes(), memberships);
                }
                if (condition.defaultBranch() != null) {
                    collectParallelMemberships(condition.defaultBranch().nodes(), memberships);
                }
            } else if (node instanceof ParallelNode parallel) {
                for (ParallelPath path : parallel.paths()) {
                    ParallelMembership membership = new ParallelMembership(
                            parallel.id(), parallel.name(), path.id(), path.name());
                    for (Node approval : approvalNodes(path.nodes())) {
                        memberships.put(approval.id(), membership);
                    }
                    collectParallelMemberships(path.nodes(), memberships);
                }
            }
        }
    }

    /** 递归收集条件节点规则（发布时冻结进 sidecar，判断与模拟共用）。 */
    public static List<ConditionNodeRules> conditionRules(List<DesignNode> nodes) {
        List<ConditionNodeRules> rules = new ArrayList<>();
        collectConditionRules(nodes, rules);
        return rules;
    }

    public static List<ConditionNodeRules> conditionRules(Definition definition) {
        return conditionRules(definition.nodes());
    }

    private static void collectConditionRules(List<DesignNode> nodes, List<ConditionNodeRules> rules) {
        if (nodes == null) {
            return;
        }
        for (DesignNode node : nodes) {
            if (node instanceof ConditionNode condition) {
                List<ConditionNodeRules.ConditionBranch> branches = new ArrayList<>();
                for (Branch branch : condition.branches()) {
                    List<ConditionNodeRules.ConditionGroup> groups = new ArrayList<>();
                    for (ConditionGroup group : branch.groups()) {
                        List<ConditionNodeRules.ConditionRule> conditions = new ArrayList<>();
                        for (Condition rule : group.conditions()) {
                            conditions.add(new ConditionNodeRules.ConditionRule(
                                    rule.field(), rule.operator(), rule.value(), rule.valueTo()));
                        }
                        groups.add(new ConditionNodeRules.ConditionGroup(conditions));
                    }
                    branches.add(new ConditionNodeRules.ConditionBranch(branch.id(), branch.name(), groups));
                }
                rules.add(new ConditionNodeRules(
                        condition.id(),
                        condition.name(),
                        branches,
                        condition.defaultBranch() == null ? null : condition.defaultBranch().id()));
                for (Branch branch : condition.branches()) {
                    collectConditionRules(branch.nodes(), rules);
                }
                if (condition.defaultBranch() != null) {
                    collectConditionRules(condition.defaultBranch().nodes(), rules);
                }
            } else if (node instanceof ParallelNode parallel) {
                for (ParallelPath path : parallel.paths()) {
                    collectConditionRules(path.nodes(), rules);
                }
            }
        }
    }
}
