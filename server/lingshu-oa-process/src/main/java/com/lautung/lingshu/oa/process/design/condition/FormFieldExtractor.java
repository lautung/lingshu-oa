package com.lautung.lingshu.oa.process.design.condition;

import org.springframework.util.StringUtils;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * form-create 规则树字段提取唯一实现（review #587）：按文档顺序遍历嵌套 children，
 * 每个稳定字段标识只保留首次出现，并携带标题、类型、必填与隐藏标记；无法解析的表单
 * 返回空表（发布检查/差异报告/条件字段目录各自决定如何处理）。
 *
 * <p>隐藏标记是「自身或祖先隐藏」的有效值：条件字段目录跳过整棵隐藏子树，
 * 而版本差异/发布检查仍可见隐藏字段以保持既有语义。
 */
public final class FormFieldExtractor {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private FormFieldExtractor() {
    }

    /** 原始字段条目：稳定标识、标题（缺省回退标识）、控件类型、必填、有效隐藏与原始规则节点。 */
    public record RawField(
            String field,
            String title,
            String type,
            boolean required,
            boolean hidden,
            JsonNode rule) {
    }

    public static List<RawField> extract(String formProps) {
        if (!StringUtils.hasText(formProps)) {
            return List.of();
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(formProps);
        } catch (Exception unparsable) {
            return List.of();
        }
        if (root == null || !root.isArray()) {
            return List.of();
        }
        Map<String, RawField> fields = new LinkedHashMap<>();
        collect(root, false, fields);
        return List.copyOf(fields.values());
    }

    private static void collect(JsonNode rules, boolean inheritedHidden, Map<String, RawField> fields) {
        if (rules == null || !rules.isArray()) {
            return;
        }
        for (JsonNode rule : rules) {
            if (rule == null || !rule.isObject()) {
                continue;
            }
            boolean hidden = inheritedHidden || isHidden(rule);
            JsonNode fieldNode = rule.get("field");
            if (fieldNode != null && fieldNode.isTextual()
                    && StringUtils.hasText(fieldNode.asText())) {
                String field = fieldNode.asText().trim();
                if (!fields.containsKey(field)) {
                    JsonNode titleNode = rule.get("title");
                    String title = titleNode != null && titleNode.isTextual()
                            && StringUtils.hasText(titleNode.asText())
                            ? titleNode.asText() : field;
                    JsonNode typeNode = rule.get("type");
                    String type = typeNode != null && typeNode.isTextual() ? typeNode.asText() : "";
                    fields.put(field, new RawField(
                            field, title, type, isRequired(rule), hidden, rule));
                }
            }
            collect(rule.get("children"), hidden, fields);
        }
    }

    private static boolean isHidden(JsonNode rule) {
        JsonNode hidden = rule.get("hidden");
        if (hidden != null && hidden.isBoolean() && hidden.booleanValue()) {
            return true;
        }
        JsonNode type = rule.get("type");
        return type != null && type.isTextual() && "hidden".equals(type.asText());
    }

    /**
     * form-create 规则是否必填的唯一 owner（ADR 0035）：{@code $required} 布尔值优先；
     * {@code $required} 非空字符串视为必填（字符串本身是自定义校验消息）；否则回退
     * {@code effect.required} 布尔值。发起动态必填与版本差异共用本判定，避免口径分叉。
     */
    public static boolean isRequired(JsonNode rule) {
        if (rule == null || !rule.isObject()) {
            return false;
        }
        JsonNode required = rule.get("$required");
        if (required != null) {
            if (required.isBoolean()) {
                return required.booleanValue();
            }
            return required.isTextual() && !required.asText().isEmpty();
        }
        JsonNode effect = rule.get("effect");
        return effect != null && effect.isObject()
                && effect.has("required") && effect.get("required").isBoolean()
                && effect.get("required").booleanValue();
    }

    /** 必填缺失消息：{@code $required} 非空字符串即自定义消息，否则回退「标题不能为空」。 */
    public static String requiredMessage(JsonNode rule, String field) {
        JsonNode required = rule == null ? null : rule.get("$required");
        if (required != null && required.isTextual() && !required.asText().isEmpty()) {
            return required.asText();
        }
        JsonNode titleNode = rule == null ? null : rule.get("title");
        String title = titleNode != null && titleNode.isTextual() ? titleNode.asText() : null;
        return title != null ? title + "不能为空" : field + "不能为空";
    }
}
