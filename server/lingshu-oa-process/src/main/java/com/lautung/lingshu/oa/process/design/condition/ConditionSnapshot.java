package com.lautung.lingshu.oa.process.design.condition;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 条件字段快照（ADR 0094）：一次审批发起时冻结、供本次审批判断路径使用的字段及其取值。
 * 持久化在 {@code oa_process.condition_snapshot}，同时作为引擎变量交给受控判断逻辑；
 * 后续业务数据变化不改变这份快照。
 *
 * <pre>
 * {
 *   "version": 1,
 *   "fields": {
 *     "amount": { "field": "amount", "label": "报销金额", "type": "AMOUNT", "value": "5000.01" },
 *     "applicantId": { "field": "applicantId", "label": "申请人", "type": "USER", "value": "4" }
 *   }
 * }
 * </pre>
 *
 * <p>金额/数字字段的取值统一以字符串保存，解析时用 {@link BigDecimal}，避免 double 丢失精度。
 * 字段存在但值为 null 表示可选字段正常为空；字段缺失表示映射失败，判断时显式失败。
 */
public record ConditionSnapshot(Map<String, Field> fields) {

    public static final int VERSION = 1;
    /** 引擎变量名：发起时由服务端写入，客户端无法指定。 */
    public static final String ENGINE_VARIABLE = "__conditionSnapshot";
    public static final String APPLICANT_ID_FIELD = "applicantId";
    public static final String APPLICANT_DEPT_ID_FIELD = "applicantDeptId";

    /** 保留的系统字段标识：值只能由服务端从申请人/组织数据推导，不接受客户端表单值。 */
    public static boolean isSystemField(String field) {
        return APPLICANT_ID_FIELD.equals(field) || APPLICANT_DEPT_ID_FIELD.equals(field);
    }

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    public ConditionSnapshot {
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }

    public record Field(String field, String label, ConditionFieldType type, Object value) {
        public String displayName() {
            return label == null || label.isBlank() ? field : label;
        }
    }

    public Optional<Field> field(String field) {
        return Optional.ofNullable(fields.get(field));
    }

    public String toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", VERSION);
        Map<String, Object> values = new LinkedHashMap<>();
        for (Map.Entry<String, Field> entry : fields.entrySet()) {
            Field field = entry.getValue();
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("field", field.field());
            line.put("label", field.label());
            line.put("type", field.type() == null ? null : field.type().name());
            line.put("value", field.value());
            values.put(entry.getKey(), line);
        }
        root.put("fields", values);
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("条件字段快照序列化失败", e);
        }
    }

    /** 读快照：损坏或版本不兼容显式失败，不当作空快照静默走默认分支。 */
    public static ConditionSnapshot parse(String json) {
        if (!StringUtils.hasText(json)) {
            throw new IllegalArgumentException("条件字段快照不能为空");
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalArgumentException("条件字段快照无法解析", e);
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("条件字段快照格式无效");
        }
        JsonNode version = root.get("version");
        if (version == null || !version.isNumber() || version.asInt() != VERSION) {
            throw new IllegalArgumentException("条件字段快照版本不支持");
        }
        JsonNode fields = root.get("fields");
        if (fields == null || !fields.isObject()) {
            throw new IllegalArgumentException("条件字段快照缺少 fields");
        }
        Map<String, Field> parsed = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : fields.properties()) {
            JsonNode line = entry.getValue();
            if (line == null || !line.isObject()) {
                throw new IllegalArgumentException("条件字段快照条目无效");
            }
            String fieldId = text(line.get("field"));
            String label = text(line.get("label"));
            ConditionFieldType type = ConditionFieldType.of(text(line.get("type")));
            if (!StringUtils.hasText(fieldId) || type == null) {
                throw new IllegalArgumentException("条件字段快照条目无效");
            }
            parsed.put(entry.getKey(), new Field(fieldId, label, type, plainValue(line.get("value"))));
        }
        return new ConditionSnapshot(parsed);
    }

    private static String text(JsonNode node) {
        return node == null || node.isNull() || !node.isTextual() ? null : node.asText();
    }

    private static Object plainValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            return node.asText();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isIntegralNumber()) {
            return node.asLong();
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonNode item : node) {
                list.add(plainValue(item));
            }
            return List.copyOf(list);
        }
        if (node.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                map.put(entry.getKey(), plainValue(entry.getValue()));
            }
            return map;
        }
        return node.toString();
    }
}
