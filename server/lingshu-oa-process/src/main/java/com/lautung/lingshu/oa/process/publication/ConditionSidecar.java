package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * {@code oa-conditions.json} sidecar（#576，ADR 0092/0094）：发布时把可视化设计的条件分支规则
 * 冻结进 content-addressed 发布产物；真实 Flowable 分流时受控判断组件只读这份冻结规则，
 * 不读模板当前行、不接受客户端指定路径。无条件的线性流程不追加条目（保持 #572 产物字节不变）。
 */
public final class ConditionSidecar {

    public static final String SIDECAR_ENTRY = "oa-conditions.json";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long FIXED_ENTRY_TIME = java.sql.Timestamp.valueOf("2026-01-01 00:00:00").getTime();

    private ConditionSidecar() {
    }

    /** 追加冻结条件规则；没有条件节点时原样返回（保持线性审批产物与 #572 一致）。 */
    public static byte[] synthesize(
            byte[] originalZip, String processDefinitionKey, List<ConditionNodeRules> conditions)
            throws IOException {
        if (conditions == null || conditions.isEmpty()) {
            return originalZip;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipInputStream source = new ZipInputStream(new ByteArrayInputStream(originalZip), StandardCharsets.UTF_8);
             ZipOutputStream target = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = source.getNextEntry()) != null) {
                if (SIDECAR_ENTRY.equals(entry.getName())) {
                    continue;
                }
                ZipEntry copy = new ZipEntry(entry.getName());
                copy.setTime(FIXED_ENTRY_TIME);
                target.putNextEntry(copy);
                source.transferTo(target);
                target.closeEntry();
            }
            ZipEntry sidecar = new ZipEntry(SIDECAR_ENTRY);
            sidecar.setTime(FIXED_ENTRY_TIME);
            target.putNextEntry(sidecar);
            target.write(toJson(conditions, processDefinitionKey));
            target.closeEntry();
        }
        return bytes.toByteArray();
    }

    public static byte[] toJson(List<ConditionNodeRules> conditions, String processDefinitionKey) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", 1);
        root.put("processDefinitionKey", processDefinitionKey);
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (ConditionNodeRules condition : conditions) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("nodeId", condition.nodeId());
            line.put("nodeName", condition.nodeName());
            line.put("defaultBranchId", condition.defaultBranchId());
            List<Map<String, Object>> branches = new ArrayList<>();
            for (ConditionNodeRules.ConditionBranch branch : condition.branches()) {
                Map<String, Object> branchLine = new LinkedHashMap<>();
                branchLine.put("id", branch.id());
                branchLine.put("name", branch.name());
                List<List<Map<String, Object>>> groups = new ArrayList<>();
                for (ConditionNodeRules.ConditionGroup group : branch.groups()) {
                    List<Map<String, Object>> rules = new ArrayList<>();
                    for (ConditionNodeRules.ConditionRule rule : group.conditions()) {
                        Map<String, Object> ruleLine = new LinkedHashMap<>();
                        ruleLine.put("field", rule.field());
                        ruleLine.put("operator", rule.operator());
                        ruleLine.put("value", rule.value());
                        ruleLine.put("valueTo", rule.valueTo());
                        rules.add(ruleLine);
                    }
                    groups.add(rules);
                }
                branchLine.put("groups", groups);
                branches.add(branchLine);
            }
            line.put("branches", branches);
            nodes.add(line);
        }
        root.put("conditions", nodes);
        try {
            return MAPPER.writeValueAsBytes(root);
        } catch (Exception e) {
            throw new IllegalStateException("oa-conditions.json 序列化失败", e);
        }
    }

    /** 读冻结规则；结构损坏按发布产物不可信显式失败，不静默走默认分支。 */
    public static List<ConditionNodeRules> parse(InputStream content) {
        try {
            JsonNode root = MAPPER.readTree(content);
            JsonNode conditions = root == null ? null : root.get("conditions");
            if (conditions == null || !conditions.isArray()) {
                throw new IllegalArgumentException("oa-conditions.json 缺少 conditions 数组");
            }
            List<ConditionNodeRules> parsed = new ArrayList<>();
            for (JsonNode line : conditions) {
                parsed.add(parseNode(line));
            }
            return List.copyOf(parsed);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("oa-conditions.json 无法读取", e);
        }
    }

    private static ConditionNodeRules parseNode(JsonNode line) {
        if (line == null || !line.isObject()) {
            throw new IllegalArgumentException("oa-conditions.json 条件节点无效");
        }
        String nodeId = text(line.get("nodeId"));
        String nodeName = text(line.get("nodeName"));
        String defaultBranchId = text(line.get("defaultBranchId"));
        if (nodeId == null || !StringUtils.hasText(nodeId)) {
            throw new IllegalArgumentException("oa-conditions.json 缺少 nodeId");
        }
        List<ConditionNodeRules.ConditionBranch> branches = new ArrayList<>();
        JsonNode branchNodes = line.get("branches");
        if (branchNodes != null && branchNodes.isArray()) {
            for (JsonNode branchNode : branchNodes) {
                branches.add(parseBranch(branchNode));
            }
        }
        return new ConditionNodeRules(nodeId, nodeName, branches, defaultBranchId);
    }

    private static ConditionNodeRules.ConditionBranch parseBranch(JsonNode branchNode) {
        if (branchNode == null || !branchNode.isObject()) {
            throw new IllegalArgumentException("oa-conditions.json 分支无效");
        }
        String id = text(branchNode.get("id"));
        String name = text(branchNode.get("name"));
        if (id == null || !StringUtils.hasText(id)) {
            throw new IllegalArgumentException("oa-conditions.json 分支缺少 id");
        }
        List<ConditionNodeRules.ConditionGroup> groups = new ArrayList<>();
        JsonNode groupNodes = branchNode.get("groups");
        if (groupNodes != null && groupNodes.isArray()) {
            for (JsonNode groupNode : groupNodes) {
                if (groupNode == null || !groupNode.isArray()) {
                    throw new IllegalArgumentException("oa-conditions.json 条件组无效");
                }
                List<ConditionNodeRules.ConditionRule> rules = new ArrayList<>();
                for (JsonNode ruleNode : groupNode) {
                    if (ruleNode == null || !ruleNode.isObject()) {
                        throw new IllegalArgumentException("oa-conditions.json 判断条件无效");
                    }
                    rules.add(new ConditionNodeRules.ConditionRule(
                            text(ruleNode.get("field")),
                            text(ruleNode.get("operator")),
                            text(ruleNode.get("value")),
                            text(ruleNode.get("valueTo"))));
                }
                groups.add(new ConditionNodeRules.ConditionGroup(rules));
            }
        }
        return new ConditionNodeRules.ConditionBranch(id, name, groups);
    }

    private static String text(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }
}
