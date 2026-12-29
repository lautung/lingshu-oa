package com.lautung.lingshu.oa.process.design.condition;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 条件字段目录抽取（ADR 0092/0094）：从通用表单的 form-create 规则里提取受支持的控件，
 * 按稳定字段标识（{@code field}）绑定，标题只作为业务名称展示。改标题不破坏已绑定的条件。
 *
 * <p>本票支持金额/数字控件：
 * <ul>
 *   <li>{@code inputNumber} / {@code number}：{@code props.precision >= 2} 视为金额，否则为数字；</li>
 *   <li>{@code input} 且 {@code props.type = number}：数字（与既有种子表单口径一致）。</li>
 * </ul>
 * 其余控件（单选、多选、布尔、日期、部门、人员、文本）留给 #578。
 */
public final class ConditionFieldCatalog {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private ConditionFieldCatalog() {
    }

    /** 从 form-create 规则 JSON 提取条件字段目录；解析失败或非数组按空目录处理。 */
    public static List<ConditionFieldDefinition> fromFormProps(String formProps) {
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
        Map<String, ConditionFieldDefinition> fields = new LinkedHashMap<>();
        collect(root, fields);
        return List.copyOf(fields.values());
    }

    /** 目录中按稳定字段标识查定义；不存在返回 null。 */
    public static ConditionFieldDefinition find(List<ConditionFieldDefinition> catalog, String field) {
        if (catalog == null || !StringUtils.hasText(field)) {
            return null;
        }
        for (ConditionFieldDefinition definition : catalog) {
            if (field.equals(definition.field())) {
                return definition;
            }
        }
        return null;
    }

    private static void collect(JsonNode rules, Map<String, ConditionFieldDefinition> fields) {
        if (rules == null || !rules.isArray()) {
            return;
        }
        for (JsonNode rule : rules) {
            if (rule == null || !rule.isObject()) {
                continue;
            }
            if (isHidden(rule)) {
                continue;
            }
            ConditionFieldDefinition definition = definitionOf(rule);
            if (definition != null) {
                fields.putIfAbsent(definition.field(), definition);
            }
            collect(rule.get("children"), fields);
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

    private static ConditionFieldDefinition definitionOf(JsonNode rule) {
        JsonNode typeNode = rule.get("type");
        if (typeNode == null || !typeNode.isTextual()) {
            return null;
        }
        JsonNode fieldNode = rule.get("field");
        if (fieldNode == null || !fieldNode.isTextual() || !StringUtils.hasText(fieldNode.asText())) {
            return null;
        }
        String field = fieldNode.asText().trim();
        String type = typeNode.asText();
        JsonNode props = rule.get("props");
        ConditionFieldType fieldType = null;
        if ("inputNumber".equals(type) || "number".equals(type)) {
            fieldType = isAmountPrecision(props) ? ConditionFieldType.AMOUNT : ConditionFieldType.NUMBER;
        } else if ("input".equals(type) && props != null && props.isObject()) {
            JsonNode propsType = props.get("type");
            if (propsType != null && propsType.isTextual() && "number".equals(propsType.asText())) {
                fieldType = isAmountPrecision(props) ? ConditionFieldType.AMOUNT : ConditionFieldType.NUMBER;
            }
        }
        if (fieldType == null) {
            return null;
        }
        JsonNode titleNode = rule.get("title");
        String label = titleNode != null && titleNode.isTextual() && StringUtils.hasText(titleNode.asText())
                ? titleNode.asText() : field;
        return ConditionFieldDefinition.of(field, label, fieldType);
    }

    private static boolean isAmountPrecision(JsonNode props) {
        if (props == null || !props.isObject()) {
            return false;
        }
        JsonNode precision = props.get("precision");
        return precision != null && precision.isNumber() && precision.asInt() >= 2;
    }
}
