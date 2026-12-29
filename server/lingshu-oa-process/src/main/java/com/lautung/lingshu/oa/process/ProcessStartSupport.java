package com.lautung.lingshu.oa.process;

import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 办事发起：把 formValues JSON 转成 Flowable 变量，并生成 oa_process 标题/等待描述。
 */
public final class ProcessStartSupport {

    /** 提交标识长度上限（ADR 0032）：通用发起与业务发起共用，对齐 uk_oa_process_idempotency_key 列宽。 */
    public static final int MAX_IDEMPOTENCY_KEY_LENGTH = 64;

    /**
     * 表单值字节上限：对齐生产 MySQL {@code oa_process.form_values TEXT} 的 65,535 字节
     * （utf8mb4 下按 UTF-8 字节计）。H2 合同库用 CLOB 不会替我们拦住超长。
     */
    public static final int MAX_FORM_VALUES_BYTES = 65_535;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<Map<String, Object>>() {};

    private ProcessStartSupport() {
    }

    public static Map<String, Object> formDataVariables(String formValues) {
        JsonNode formData = formDataNode(formValues);
        if (formData == null) {
            return Collections.emptyMap();
        }
        Map<String, Object> parsed = OBJECT_MAPPER.convertValue(formData, MAP_TYPE);
        return parsed == null ? Collections.emptyMap() : parsed;
    }

    /**
     * 空值仍允许（无表单的模板）；有内容时必须是带 {@code formData} 对象的合法 JSON。
     */
    public static boolean isValidFormValues(String formValues) {
        return !StringUtils.hasText(formValues) || formDataNode(formValues) != null;
    }

    /** 表单值能否落入生产 {@code oa_process.form_values TEXT} 列（非空时按 UTF-8 字节计）。 */
    public static boolean isFormValuesWithinLimit(String formValues) {
        return formValues == null
                || formValues.getBytes(StandardCharsets.UTF_8).length <= MAX_FORM_VALUES_BYTES;
    }

    /**
     * 已发布模板的动态必填（ADR 0035）：按 form-create 语义解释 formProps，
     * 返回为空必填字段的消息，规则顺序即消息顺序。没有就返回空列表。
     *
     * <p>只校验静态可判定的必填（server ⊆ client）：客户端不渲染的字段不校验，
     * 条件字段在服务端无法求值也跳过，保证服务端不会拒绝一个客户端同样放行的提交。
     * 空值定义与 form-create 的 is.empty 完全一致：缺失、null、空串、空数组算空，
     * 纯空白串、0、false、空对象不算空。formProps 解析失败按无约束处理（fail-open）。
     */
    public static List<String> missingRequiredMessages(String formProps, String formValues) {
        return missingRequiredMessages(formProps, formValues, null);
    }

    /**
     * 限定必填校验范围的重载（review #587）：只校验 {@code fieldScope} 内的字段，
     * 供模拟运行按「条件字段目录 + 系统字段」校验，非条件表单字段不阻塞模拟；
     * {@code fieldScope == null} 表示全部字段（真实发起）。
     */
    public static List<String> missingRequiredMessages(String formProps, String formValues,
                                                       Set<String> fieldScope) {
        List<String> messages = new ArrayList<>();
        collectMissingRequired(rulesRoot(formProps), formDataNode(formValues), messages, fieldScope);
        return messages;
    }

    private static JsonNode rulesRoot(String formProps) {
        if (!StringUtils.hasText(formProps)) {
            return null;
        }
        try {
            JsonNode root = OBJECT_MAPPER.readTree(formProps);
            return root.isArray() ? root : null;
        } catch (Exception ignored) {
            // formProps 坏了按无约束处理：这种模板客户端也渲染不出来，用户到不了提交
            return null;
        }
    }

    private static void collectMissingRequired(JsonNode rules, JsonNode formData,
                                               List<String> messages, Set<String> fieldScope) {
        if (rules == null || !rules.isArray()) {
            return;
        }
        for (JsonNode rule : rules) {
            if (!rule.isObject() || isSkippedRule(rule)) {
                continue;
            }
            String field = textOf(rule.get("field"));
            if (field != null && (fieldScope == null || fieldScope.contains(field))
                    && isRequired(rule)
                    && isEmptyValue(formData == null ? null : formData.get(field))) {
                messages.add(requiredMessage(rule, field));
            }
            collectMissingRequired(rule.get("children"), formData, messages, fieldScope);
        }
    }

    private static boolean isRequired(JsonNode rule) {
        JsonNode required = rule.get("$required");
        if (required != null) {
            if (required.isBoolean()) {
                return required.booleanValue();
            }
            // form-create：$required 为字符串时是必填，字符串本身作为校验消息
            return required.isTextual() && !required.asText().isEmpty();
        }
        JsonNode effect = rule.get("effect");
        return effect != null && effect.isObject()
                && effect.has("required") && effect.get("required").isBoolean()
                && effect.get("required").booleanValue();
    }

    /**
     * hidden 与 type=hidden 客户端不渲染、自然不校验；control 的条件在服务端无法求值，
     * 整体跳过——否则客户端按条件藏起来的字段会把用户死锁在发起页。display=false 客户端仍校验，这里也校验。
     */
    private static boolean isSkippedRule(JsonNode rule) {
        JsonNode hidden = rule.get("hidden");
        if (hidden != null && hidden.isBoolean() && hidden.booleanValue()) {
            return true;
        }
        if ("hidden".equals(textOf(rule.get("type")))) {
            return true;
        }
        JsonNode control = rule.get("control");
        return control != null && !control.isNull();
    }

    private static boolean isEmptyValue(JsonNode value) {
        if (value == null || value.isNull()) {
            return true;
        }
        if (value.isTextual()) {
            return value.asText().isEmpty();
        }
        return value.isArray() && value.isEmpty();
    }

    private static String requiredMessage(JsonNode rule, String field) {
        JsonNode required = rule.get("$required");
        if (required != null && required.isTextual() && !required.asText().isEmpty()) {
            return required.asText();
        }
        String title = textOf(rule.get("title"));
        return title != null ? title + "不能为空" : field + "不能为空";
    }

    private static String textOf(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }

    private static JsonNode formDataNode(String formValues) {
        if (!StringUtils.hasText(formValues)) {
            return null;
        }
        try {
            JsonNode root = OBJECT_MAPPER.readTree(formValues);
            JsonNode formData = root.get("formData");
            return formData != null && formData.isObject() ? formData : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static Map<String, Object> engineVariables(String formValues) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("data", formDataVariables(formValues));
        return variables;
    }

    /** 引擎变量 + 发起时冻结的条件字段快照（#576）：快照由服务端写入，客户端无法指定。 */
    public static Map<String, Object> engineVariables(String formValues, String conditionSnapshot) {
        Map<String, Object> variables = engineVariables(formValues);
        if (StringUtils.hasText(conditionSnapshot)) {
            variables.put(com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot.ENGINE_VARIABLE,
                    conditionSnapshot);
        }
        return variables;
    }

    /**
     * 业务发起的提交快照（#289，ADR 0067）：摘要文本写进 {@code form_values} 的
     * {@code formShowData}，走现有详情页渲染路径（客户端按 formShowData 键值逐行渲染）；
     * {@code formData} 留空对象——业务发起不填模板表单，形状与无表单模板的通用发起一致。
     * 提交时定稿，之后改单据不影响在途审批。
     */
    public static String businessFormValues(String summaryText) {
        Map<String, Object> formShowData = new LinkedHashMap<>();
        if (StringUtils.hasText(summaryText)) {
            formShowData.put(SUMMARY_FIELD_KEY, summaryText);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("formData", Map.of());
        root.put("formShowData", formShowData);
        try {
            return OBJECT_MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("业务提交快照序列化失败", e);
        }
    }

    /** 业务快照在 formShowData 里的展示键：客户端详情按键名渲染成一行摘要。 */
    public static final String SUMMARY_FIELD_KEY = "摘要";

    public static String title(String userName, String templateName) {
        return userName + "发起" + templateName + "申请";
    }

    /**
     * 审批编号：13 位毫秒时间前缀 + 审批主键（纯数字，保留既有编号展示形态）。
     * 主键全局唯一，同毫秒并发发起不会重复；最长 32 位，满足 {@code process_code VARCHAR(50)}。
     */
    public static String processCode(long timestampMillis, Long processId) {
        if (processId == null) {
            throw new IllegalArgumentException("审批主键不能为空");
        }
        return String.format(Locale.ROOT, "%013d%s", timestampMillis, processId);
    }

    public static String waitingDescription(List<String> approverNames) {
        if (CollectionUtils.isEmpty(approverNames)) {
            return "等待审批";
        }
        return "等待" + String.join(",", approverNames) + "审批";
    }
}
