package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.process.approval.ApprovalMode;
import com.lautung.lingshu.oa.process.approval.ApproverSourceType;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code oa-approvers.json} sidecar（ADR 0069，#285）：发布时把审批人规则与上传 zip
 * 合成一个 content-addressed 发布产物，TASK_CREATED 监听器按部署里冻结的这份 sidecar
 * 解析，不读「当前模板」。
 *
 * <p>纯函数 module。合成件条目时间戳固定：同一份上传 zip + 同一份规则永远得到同一个
 * 内容摘要（content-addressed 复用同一文件，不制造第二份产物）。
 */
public final class ApproverSidecar {

    public static final String SIDECAR_ENTRY = "oa-approvers.json";

    /**
     * 冻结的单节点规则：节点 id、来源类型、目标 id、BPMN 步序（1 起始）、可选自审策略
     * （#575，ADR 0092）、可选节点审批方式（#599）、可选节点名称（#600，仅并行路径内节点
     * 写入，用于把无人可审失败定位到具体节点）与可选备用审批人（#601，仅显式配置时写入，
     * 组织缺员时启用；旧产物为空）。旧模板/旧产物的新增字段为空，分别沿用 ADR 0069 语义、
     * 或签、既有「第 N 步」失败文案与不启用备用审批人。
     */
    public record SidecarRule(
            String taskDefinitionKey,
            String sourceType,
            Long targetId,
            int order,
            Options options) {

        /**
         * 可选冻结配置（自审策略 #575、审批方式 #599、节点名称 #600、备用审批人 #601、
         * 办理时限 #603）：未配置项保持 null，序列化时缺省不落盘以兼容旧产物形状。
         */
        public record Options(
                String selfApprovalMode,
                Long transferUser,
                String approvalMode,
                String nodeName,
                String backupSourceType,
                Long backupTargetId,
                Integer timeLimitHours) {

            public static final Options NONE =
                    new Options(null, null, null, null, null, null, null);
        }

        public SidecarRule {
            options = options == null ? Options.NONE : options;
        }

        /** 以核心四项 + 可选配置链构建冻结规则，避免 11 参数长列表与历史兼容构造重载。 */
        public static Builder builder(String taskDefinitionKey, String sourceType, Long targetId, int order) {
            return new Builder(taskDefinitionKey, sourceType, targetId, order);
        }

        public static final class Builder {
            private final String taskDefinitionKey;
            private final String sourceType;
            private final Long targetId;
            private final int order;
            private String selfApprovalMode;
            private Long transferUser;
            private String approvalMode;
            private String nodeName;
            private String backupSourceType;
            private Long backupTargetId;
            private Integer timeLimitHours;

            private Builder(String taskDefinitionKey, String sourceType, Long targetId, int order) {
                this.taskDefinitionKey = taskDefinitionKey;
                this.sourceType = sourceType;
                this.targetId = targetId;
                this.order = order;
            }

            public Builder selfApproval(String selfApprovalMode, Long transferUser) {
                this.selfApprovalMode = selfApprovalMode;
                this.transferUser = transferUser;
                return this;
            }

            public Builder approvalMode(String approvalMode) {
                this.approvalMode = approvalMode;
                return this;
            }

            public Builder nodeName(String nodeName) {
                this.nodeName = nodeName;
                return this;
            }

            public Builder backupApprover(String backupSourceType, Long backupTargetId) {
                this.backupSourceType = backupSourceType;
                this.backupTargetId = backupTargetId;
                return this;
            }

            public Builder timeLimitHours(Integer timeLimitHours) {
                this.timeLimitHours = timeLimitHours;
                return this;
            }

            public SidecarRule build() {
                return new SidecarRule(taskDefinitionKey, sourceType, targetId, order,
                        new Options(selfApprovalMode, transferUser, approvalMode, nodeName,
                                backupSourceType, backupTargetId, timeLimitHours));
            }
        }

        public String selfApprovalMode() {
            return options.selfApprovalMode();
        }

        public Long transferUser() {
            return options.transferUser();
        }

        public String approvalMode() {
            return options.approvalMode();
        }

        public String nodeName() {
            return options.nodeName();
        }

        public String backupSourceType() {
            return options.backupSourceType();
        }

        public Long backupTargetId() {
            return options.backupTargetId();
        }

        public Integer timeLimitHours() {
            return options.timeLimitHours();
        }

        /** 是否会签节点：只有显式冻结的 COUNTERSIGN 才会签。 */
        public boolean countersign() {
            return ApprovalMode.COUNTERSIGN.name().equals(approvalMode());
        }

        /** 是否配置了备用审批人（仅组织缺员时启用）。 */
        public boolean hasBackupApprover() {
            return backupSourceType() != null && !backupSourceType().isBlank();
        }

        /** 节点办理时限（自然小时，#603）；null 表示不限时。 */
        public boolean hasTimeLimit() {
            return timeLimitHours() != null;
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ApproverSidecar() {
    }

    /** 视觉节点审批方式 → 冻结 sidecar 值：只有会签写入，或签留空保持旧产物形状。 */
    public static String freezeApprovalMode(String approvalMode) {
        return ApprovalMode.COUNTERSIGN.name().equals(approvalMode)
                ? ApprovalMode.COUNTERSIGN.name() : null;
    }

    /**
     * 可视化节点 → 冻结 sidecar 行（#575/#599/#600）：并行路径内的节点额外冻结节点名称，
     * 无人可审失败时把节点名带进对外文案；非并行节点保持旧产物字节形状。
     */
    public static List<SidecarRule> visualRules(
            List<ProcessDesignDefinition.Node> approvals,
            List<BpmnUserTasks.UserTaskRef> userTasks,
            Map<String, ProcessDesignDefinition.ParallelMembership> parallelMemberships) {
        List<SidecarRule> rules = new ArrayList<>(approvals == null ? 0 : approvals.size());
        if (approvals == null) {
            return rules;
        }
        for (ProcessDesignDefinition.Node node : approvals) {
            ProcessDesignDefinition.SelfApproval selfApproval = node.selfApproval() == null
                    ? ProcessDesignDefinition.SelfApproval.DEFAULT : node.selfApproval();
            boolean inParallel = parallelMemberships != null
                    && parallelMemberships.containsKey(node.id());
            ProcessDesignDefinition.Approver backup = node.hasBackupApprover()
                    ? node.backupApprover() : null;
            rules.add(SidecarRule.builder(
                            node.id(),
                            node.approver().sourceType(),
                            node.approver().targetId(),
                            BpmnUserTasks.orderOf(node.id(), userTasks))
                    .selfApproval(selfApproval.mode(), selfApproval.transferUser())
                    .approvalMode(freezeApprovalMode(node.approvalMode()))
                    .nodeName(inParallel ? node.name() : null)
                    .backupApprover(
                            backup == null ? null : backup.sourceType(),
                            backup == null ? null : backup.targetId())
                    .timeLimitHours(node.timeLimitHours())
                    .build());
        }
        return rules;
    }

    /**
     * 合成发布产物：原 zip 的全部条目原样拷入（同名 sidecar 条目被 ours 取代），
     * 末尾追加 {@link #SIDECAR_ENTRY}。
     */
    public static byte[] synthesize(byte[] originalZip, String processDefinitionKey, List<SidecarRule> rules)
            throws IOException {
        return SidecarZip.synthesize(originalZip, SIDECAR_ENTRY, toJson(rules, processDefinitionKey));
    }

    public static byte[] toJson(List<SidecarRule> rules, String processDefinitionKey) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", 1);
        root.put("processDefinitionKey", processDefinitionKey);
        List<Map<String, Object>> lines = new ArrayList<>();
        for (SidecarRule rule : rules) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("taskDefinitionKey", rule.taskDefinitionKey());
            line.put("sourceType", rule.sourceType());
            line.put("targetId", rule.targetId());
            line.put("order", rule.order());
            if (rule.selfApprovalMode() != null) {
                line.put("selfApprovalMode", rule.selfApprovalMode());
            }
            if (rule.transferUser() != null) {
                line.put("transferUser", rule.transferUser());
            }
            if (rule.approvalMode() != null
                    && !ApprovalMode.OR.name().equals(rule.approvalMode())) {
                line.put("approvalMode", rule.approvalMode());
            }
            if (rule.nodeName() != null && !rule.nodeName().isBlank()) {
                line.put("nodeName", rule.nodeName());
            }
            if (rule.backupSourceType() != null && !rule.backupSourceType().isBlank()) {
                line.put("backupSourceType", rule.backupSourceType());
                if (rule.backupTargetId() != null) {
                    line.put("backupTargetId", rule.backupTargetId());
                }
            }
            if (rule.timeLimitHours() != null) {
                line.put("timeLimitHours", rule.timeLimitHours());
            }
            lines.add(line);
        }
        root.put("rules", lines);
        return MAPPER.writeValueAsBytes(root);
    }

    /**
     * 读冻结的 sidecar。结构坏掉的 sidecar 属于发布产物被篡改：抛 IllegalArgumentException
     * 让监听器把它当解析失败处理（显式失败，不静默跳过）。
     */
    public static List<SidecarRule> parse(InputStream content) {
        try {
            JsonNode root = MAPPER.readTree(content);
            JsonNode rules = root == null ? null : root.get("rules");
            if (rules == null || !rules.isArray()) {
                throw new IllegalArgumentException("oa-approvers.json 缺少 rules 数组");
            }
            List<SidecarRule> parsed = new ArrayList<>();
            for (JsonNode line : rules) {
                JsonNode key = line.get("taskDefinitionKey");
                JsonNode sourceType = line.get("sourceType");
                if (key == null || !key.isString() || sourceType == null || !sourceType.isString()) {
                    throw new IllegalArgumentException("oa-approvers.json 规则行不完整");
                }
                JsonNode targetId = line.get("targetId");
                JsonNode order = line.get("order");
                String selfApprovalMode = optionalText(line.get("selfApprovalMode"));
                if (selfApprovalMode != null && !isSelfApprovalMode(selfApprovalMode)) {
                    throw new IllegalArgumentException("oa-approvers.json 自审策略无效");
                }
                Long transferUser = optionalPositiveId(line.get("transferUser"));
                String approvalMode = optionalApprovalMode(line.get("approvalMode"));
                String nodeName = optionalText(line.get("nodeName"));
                String backupSourceType = optionalText(line.get("backupSourceType"));
                if (backupSourceType != null && ApproverSourceType.of(backupSourceType) == null) {
                    throw new IllegalArgumentException("oa-approvers.json 备用审批人来源无效");
                }
                Long backupTargetId = optionalPositiveId(line.get("backupTargetId"));
                if (backupTargetId != null && backupSourceType == null) {
                    throw new IllegalArgumentException("oa-approvers.json 规则行不完整");
                }
                Integer timeLimitHours = optionalTimeLimitHours(line.get("timeLimitHours"));
                parsed.add(SidecarRule.builder(
                                key.asText(),
                                sourceType.asText(),
                                targetId == null || targetId.isNull() ? null : targetId.asLong(),
                                order == null || order.isNull() ? 0 : order.asInt())
                        .selfApproval(selfApprovalMode, transferUser)
                        .approvalMode(approvalMode)
                        .nodeName(nodeName)
                        .backupApprover(backupSourceType, backupTargetId)
                        .timeLimitHours(timeLimitHours)
                        .build());
            }
            return List.copyOf(parsed);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("oa-approvers.json 无法读取", e);
        }
    }

    private static boolean isSelfApprovalMode(String value) {
        return "DENY".equals(value) || "ALLOW".equals(value) || "TRANSFER".equals(value);
    }

    /** 审批方式缺省/OR 归一为 null（或签）；只有 COUNTERSIGN 保留，未知值显式失败。 */
    private static String optionalApprovalMode(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isString()) {
            throw new IllegalArgumentException("oa-approvers.json 审批方式无效");
        }
        ApprovalMode mode = ApprovalMode.of(node.asText().trim());
        if (mode == null) {
            throw new IllegalArgumentException("oa-approvers.json 审批方式无效");
        }
        return mode == ApprovalMode.OR ? null : mode.name();
    }

    private static String optionalText(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isString()) {
            throw new IllegalArgumentException("oa-approvers.json 规则行不完整");
        }
        String text = node.asText();
        return text.isEmpty() ? null : text;
    }

    private static Long optionalPositiveId(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber() || node.asLong() <= 0) {
            throw new IllegalArgumentException("oa-approvers.json 规则行不完整");
        }
        return node.asLong();
    }

    /** 办理时限（#603）缺省为 null（不限时）；显式给出时必须是正的自然小时整数。 */
    private static Integer optionalTimeLimitHours(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber()) {
            throw new IllegalArgumentException("oa-approvers.json 办理时限无效");
        }
        long hours = node.asLong();
        if (hours <= 0 || hours > ProcessDesignDefinition.MAX_TIME_LIMIT_HOURS) {
            throw new IllegalArgumentException("oa-approvers.json 办理时限无效");
        }
        return (int) hours;
    }
}
