package com.lautung.lingshu.oa.process.design.condition;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 条件字段目录抽取（ADR 0092/0094）：从通用表单的 form-create 规则里提取受支持的控件，
 * 按稳定字段标识（{@code field}）绑定，标题只作为业务名称展示。改标题不破坏已绑定的条件。
 *
 * <p>控件口径（与 form-create designer 3.x 默认规则对齐，前端同口径）：
 * <ul>
 *   <li>{@code inputNumber} / {@code number}，或 {@code input} 且 {@code props.type=number}：
 *       {@code props.precision >= 2} 视为金额，否则为数字；</li>
 *   <li>{@code input}（含 {@code props.type=textarea}）与 {@code textarea}：文本；</li>
 *   <li>{@code radio}、单选 {@code select}：单选；</li>
 *   <li>{@code select} 且 {@code props.multiple=true}、带选项的 {@code checkbox}：多选；</li>
 *   <li>{@code switch}、不带选项的 {@code checkbox}：布尔；</li>
 *   <li>{@code datePicker}/{@code date}（单日期，不含日期区间）：日期；</li>
 *   <li>{@code dept}/{@code deptSelect}/{@code department}：部门；
 *       {@code user}/{@code userSelect}/{@code person}：人员（若表单扩展了此类控件）。</li>
 * </ul>
 * 其余控件（附件、富文本、明细表格、日期区间等）不直接参与判断。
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
        ConditionFieldType fieldType = classify(type, props, rule);
        if (fieldType == null) {
            return null;
        }
        JsonNode titleNode = rule.get("title");
        String label = titleNode != null && titleNode.isTextual() && StringUtils.hasText(titleNode.asText())
                ? titleNode.asText() : field;
        List<ConditionFieldDefinition.Option> options = extractOptions(rule, props);
        return ConditionFieldDefinition.of(field, label, fieldType, options);
    }

    private static ConditionFieldType classify(String type, JsonNode props, JsonNode rule) {
        return switch (type) {
            case "inputNumber", "number" -> isAmountPrecision(props)
                    ? ConditionFieldType.AMOUNT : ConditionFieldType.NUMBER;
            case "input" -> inputFieldType(props);
            case "textarea" -> ConditionFieldType.TEXT;
            case "radio" -> ConditionFieldType.OPTION;
            case "select" -> isTrue(props, "multiple")
                    ? ConditionFieldType.MULTI_OPTION : ConditionFieldType.OPTION;
            case "checkbox" -> hasOptions(rule, props)
                    ? ConditionFieldType.MULTI_OPTION : ConditionFieldType.BOOLEAN;
            case "switch" -> ConditionFieldType.BOOLEAN;
            case "datePicker", "date" -> isComparableDate(props) ? ConditionFieldType.DATE : null;
            case "dept", "deptSelect", "department" -> ConditionFieldType.DEPT;
            case "user", "userSelect", "person" -> ConditionFieldType.USER;
            default -> null;
        };
    }

    private static ConditionFieldType inputFieldType(JsonNode props) {
        String inputType = text(props, "type");
        if ("number".equals(inputType)) {
            return isAmountPrecision(props) ? ConditionFieldType.AMOUNT : ConditionFieldType.NUMBER;
        }
        if ("date".equals(inputType)) {
            return ConditionFieldType.DATE;
        }
        return ConditionFieldType.TEXT;
    }

    private static boolean isAmountPrecision(JsonNode props) {
        if (props == null || !props.isObject()) {
            return false;
        }
        JsonNode precision = props.get("precision");
        return precision != null && precision.isNumber() && precision.asInt() >= 2;
    }

    private static boolean isTrue(JsonNode props, String name) {
        if (props == null || !props.isObject()) {
            return false;
        }
        JsonNode node = props.get(name);
        return node != null && node.isBoolean() && node.booleanValue();
    }

    private static String text(JsonNode props, String name) {
        if (props == null || !props.isObject()) {
            return null;
        }
        JsonNode node = props.get(name);
        return node != null && node.isTextual() ? node.asText() : null;
    }

    /** 只接受单一日期控件；日期区间/日期时间等取值形状无法按 yyyy-MM-dd 精确判断，不进入目录。 */
    private static boolean isComparableDate(JsonNode props) {
        String pickerType = text(props, "type");
        return !StringUtils.hasText(pickerType) || "date".equals(pickerType);
    }

    private static boolean hasOptions(JsonNode rule, JsonNode props) {
        JsonNode options = rule.get("options");
        if (options != null && options.isArray() && !options.isEmpty()) {
            return true;
        }
        return props != null && props.isObject()
                && props.get("options") != null && props.get("options").isArray()
                && !props.get("options").isEmpty();
    }

    private static List<ConditionFieldDefinition.Option> extractOptions(JsonNode rule, JsonNode props) {
        JsonNode options = rule.get("options");
        if (options == null || !options.isArray()) {
            options = props != null && props.isObject() ? props.get("options") : null;
        }
        if (options == null || !options.isArray()) {
            return List.of();
        }
        List<ConditionFieldDefinition.Option> result = new ArrayList<>();
        Set<String> seenValues = new LinkedHashSet<>();
        for (JsonNode option : options) {
            if (option == null || !option.isObject()) {
                continue;
            }
            JsonNode valueNode = option.get("value");
            if (valueNode == null || valueNode.isNull()
                    || !(valueNode.isTextual() || valueNode.isNumber() || valueNode.isBoolean())) {
                continue;
            }
            String value = valueNode.asText().trim();
            if (value.isEmpty() || !seenValues.add(value)) {
                continue;
            }
            JsonNode labelNode = option.get("label");
            String label = labelNode != null && labelNode.isTextual()
                    && StringUtils.hasText(labelNode.asText())
                    ? labelNode.asText() : value;
            result.add(new ConditionFieldDefinition.Option(label, value));
        }
        return result;
    }
}
