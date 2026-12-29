package com.lautung.lingshu.oa.process.design;

import com.lautung.lingshu.oa.process.approval.ApproverSourceType;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 可视化流程设计定义（ADR 0091/0094）：结构化 JSON 是可视化版本的唯一编辑依据。
 *
 * <p>当前结构（version=1）：
 * <pre>
 * {
 *   "version": 1,
 *   "nodes": [
 *     {
 *       "id": "node_1",
 *       "type": "APPROVAL",
 *       "name": "部门负责人审批",
 *       "approver": { "sourceType": "DEPT_LEADER", "targetId": null },
 *       "position": { "x": 0, "y": 0 }
 *     }
 *   ]
 * }
 * </pre>
 *
 * <p>结构为后续多级审批、条件分支、嵌套、自审策略与审批人来源扩展保留未知字段：
 * 服务端保存原文不重写 JSON，解析只读取本票需要的字段。节点顺序即顺序审批顺序；
 * 后续版本的节点类型/分支可在此基础上增加，不要求本票提前实现。
 *
 * <p>保存只拒绝结构损坏或无法解析的内容（允许暂缺审批人、空白流程）；
 * 发布要求至少一个审批节点且每个节点有可用审批人来源。
 */
public final class ProcessDesignDefinition {

    public static final int SUPPORTED_VERSION = 1;
    public static final String NODE_TYPE_APPROVAL = "APPROVAL";

    private static final Pattern NODE_ID = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,63}");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ProcessDesignDefinition() {
    }

    /** 审批人配置：可视化为空时 sourceType/targetId 为 null（允许保存，发布时拒绝）。 */
    public record Approver(String sourceType, Long targetId) {
        public static final Approver EMPTY = new Approver(null, null);

        public boolean isEmpty() {
            return !StringUtils.hasText(sourceType);
        }
    }

    public record Node(String id, String name, Approver approver, double x, double y) {
    }

    /**
     * 保存侧校验并解析设计定义：JSON 可解析、version 支持、nodes 为数组、节点 id 唯一合法、
     * 类型受支持、名称非空、位置数字（如给出）。允许 nodes 为空或节点暂缺审批人。
     */
    public static List<Node> parseForSave(String json) {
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
        List<Node> parsed = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (JsonNode node : nodes) {
            parsed.add(parseNode(node, seenIds));
        }
        return List.copyOf(parsed);
    }

    /**
     * 发布侧校验：先过保存结构，再要求至少一个审批节点，且每个节点审批人来源完整。
     */
    public static List<Node> requirePublishable(String json) {
        List<Node> nodes = parseForSave(json);
        if (nodes.isEmpty()) {
            throw new IllegalArgumentException("流程至少需要一个审批节点");
        }
        for (Node node : nodes) {
            if (node.approver() == null || node.approver().isEmpty()) {
                throw new IllegalArgumentException("审批节点[" + node.name() + "]缺少审批人来源");
            }
            ApproverSourceType sourceType = ApproverSourceType.of(node.approver().sourceType());
            if (sourceType == null) {
                throw new IllegalArgumentException("审批节点[" + node.name() + "]的审批人来源无效");
            }
            if ((sourceType == ApproverSourceType.ROLE || sourceType == ApproverSourceType.POST)
                    && node.approver().targetId() == null) {
                throw new IllegalArgumentException("审批节点[" + node.name() + "]缺少"
                        + sourceType.label() + "目标");
            }
        }
        return nodes;
    }

    private static Node parseNode(JsonNode node, Set<String> seenIds) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("审批节点必须为 JSON 对象");
        }
        JsonNode idNode = node.get("id");
        if (idNode == null || !idNode.isString() || !StringUtils.hasText(idNode.asText())) {
            throw new IllegalArgumentException("审批节点标识不能为空");
        }
        String id = idNode.asText().trim();
        if (!NODE_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("审批节点标识无效");
        }
        if (!seenIds.add(id)) {
            throw new IllegalArgumentException("审批节点标识重复：" + id);
        }
        JsonNode typeNode = node.get("type");
        if (typeNode == null || !typeNode.isString() || !NODE_TYPE_APPROVAL.equals(typeNode.asText())) {
            throw new IllegalArgumentException("不支持的节点类型");
        }
        JsonNode nameNode = node.get("name");
        if (nameNode == null || !nameNode.isString() || !StringUtils.hasText(nameNode.asText())) {
            throw new IllegalArgumentException("审批节点名称不能为空");
        }
        String name = nameNode.asText();
        Approver approver = parseApprover(node.get("approver"), name);
        double x = 0;
        double y = 0;
        JsonNode position = node.get("position");
        if (position != null && !position.isNull()) {
            if (!position.isObject()) {
                throw new IllegalArgumentException("审批节点[" + name + "]的位置信息无效");
            }
            x = coordinate(position.get("x"), name);
            y = coordinate(position.get("y"), name);
        }
        return new Node(id, name, approver, x, y);
    }

    private static Approver parseApprover(JsonNode node, String nodeName) {
        if (node == null || node.isNull()) {
            return Approver.EMPTY;
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException("审批节点[" + nodeName + "]的审批人配置无效");
        }
        JsonNode sourceNode = node.get("sourceType");
        String sourceType = null;
        if (sourceNode != null && !sourceNode.isNull()) {
            if (!sourceNode.isString()) {
                throw new IllegalArgumentException("审批节点[" + nodeName + "]的审批人来源无效");
            }
            String text = sourceNode.asText().trim();
            if (StringUtils.hasText(text)) {
                if (ApproverSourceType.of(text) == null) {
                    throw new IllegalArgumentException("审批节点[" + nodeName + "]的审批人来源无效");
                }
                sourceType = text;
            }
        }
        Long targetId = null;
        JsonNode targetNode = node.get("targetId");
        if (targetNode != null && !targetNode.isNull()) {
            targetId = integralValue(targetNode, "审批节点[" + nodeName + "]的审批人目标无效");
            if (targetId != null && targetId <= 0) {
                throw new IllegalArgumentException("审批节点[" + nodeName + "]的审批人目标无效");
            }
        }
        if (sourceType == null && targetId != null) {
            throw new IllegalArgumentException("审批节点[" + nodeName + "]缺少审批人来源");
        }
        return new Approver(sourceType, targetId);
    }

    private static double coordinate(JsonNode node, String nodeName) {
        if (node == null || node.isNull()) {
            return 0;
        }
        if (!node.isNumber()) {
            throw new IllegalArgumentException("审批节点[" + nodeName + "]的位置信息无效");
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
}
