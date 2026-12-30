package com.lautung.lingshu.oa.process.design.condition;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 发起事务内构建条件字段快照（ADR 0094）：通用表单取值 + 申请部门/申请人 +
 * 业务字段提供方值，一次性固定在 {@code oa_process.condition_snapshot} 并交给引擎。
 * 业务字段只信服务端提供方，不接受客户端提交的判断结果或路径。
 *
 * <p>取值按字段类型规范化为稳定形状：金额/数字、部门/人员为字符串；日期为 ISO
 * {@code yyyy-MM-dd}；布尔为 boolean；多选为字符串数组；文本/单选为字符串。
 * 可选空值保留为 null（或空数组）；格式异常在发起时即 201 明确失败（校验先于写），
 * 绝不把异常取值冻结进快照后落入默认分支。
 */
@Component
public class ConditionSnapshotService {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private final ProcessOrgReadRepository orgReadRepository;
    private final ConditionFieldProviderRegistry providerRegistry;

    public ConditionSnapshotService(
            ProcessOrgReadRepository orgReadRepository,
            ConditionFieldProviderRegistry providerRegistry) {
        this.orgReadRepository = orgReadRepository;
        this.providerRegistry = providerRegistry;
    }

    /** 模板可用的条件字段目录：通用表单提取 + 业务字段提供方声明。 */
    public List<ConditionFieldDefinition> catalogFor(ProcessTemplate template, String businessType) {
        List<ConditionFieldDefinition> generic =
                ConditionFieldCatalog.fromFormProps(template == null ? null : template.getFormProps());
        List<ConditionFieldDefinition> provided = providerRegistry.fieldsFor(businessType);
        return ConditionFieldProviderRegistry.merge(generic, provided);
    }

    /**
     * 在发起事务内构建本次审批的条件字段快照。
     *
     * @param applicant   发起人（服务端解析）
     * @param template    已解析的已发布模板版本（可信表单定义）
     * @param formValues  客户端提交的表单值（只作为表单字段取值，不当作判断结果）
     * @param businessType 业务类型（通用审批为空）
     * @param businessId  业务单据 id（通用审批为空）
     */
    public String snapshotJson(
            SysUser applicant,
            ProcessTemplate template,
            String formValues,
            String businessType,
            Long businessId) {
        List<ConditionFieldDefinition> catalog = catalogFor(template, businessType);
        Map<String, ConditionSnapshot.Field> fields = new LinkedHashMap<>();
        JsonNode formData = formDataNode(formValues);
        for (ConditionFieldDefinition definition : catalog) {
            if (ConditionSnapshot.isSystemField(definition.field())) {
                continue;
            }
            Object value = normalizeAndValidate(formFieldValue(formData, definition), definition);
            fields.put(definition.field(), new ConditionSnapshot.Field(
                    definition.field(), definition.displayName(), definition.type(), value));
        }
        BusinessConditionContext context = new BusinessConditionContext(
                applicant == null ? null : applicant.getId(), businessType, businessId, formValues);
        Map<String, Object> providedValues = providerRegistry.valuesFor(context);
        for (ConditionFieldDefinition definition : catalog) {
            if (ConditionSnapshot.isSystemField(definition.field())) {
                continue;
            }
            if (!providedValues.containsKey(definition.field())) {
                continue;
            }
            Object value = normalizeAndValidate(providedValues.get(definition.field()), definition);
            fields.put(definition.field(), new ConditionSnapshot.Field(
                    definition.field(), definition.displayName(), definition.type(), value));
        }
        addSystemFields(fields, applicant);
        return new ConditionSnapshot(fields).toJson();
    }

    /**
     * 按类型规范化并校验取值（校验先于写）：可选空值允许；金额/数字走 BigDecimal 精确文本；
     * 日期严格 ISO；布尔只认布尔；多选只认数组；部门/人员只认正整数标识。格式异常 201 明确失败。
     * 公开给只读模拟（#581）按同一口径校验手填测试数据。
     */
    public static Object normalizeValue(ConditionFieldDefinition definition, Object raw) {
        return normalizeAndValidate(raw, definition);
    }

    private static Object normalizeAndValidate(Object raw, ConditionFieldDefinition definition) {
        if (raw == null) {
            return null;
        }
        String label = definition.displayName();
        ConditionFieldType type = definition.type();
        if (type.numeric()) {
            return normalizeNumeric(raw, type, label);
        }
        return switch (type) {
            case DATE -> normalizeDate(raw, label);
            case BOOLEAN -> normalizeBoolean(raw, label);
            case MULTI_OPTION -> normalizeMultiOption(raw, label);
            case OPTION, TEXT -> normalizeText(raw, label);
            case DEPT, USER -> normalizeId(raw, label);
            default -> raw;
        };
    }

    private static Object normalizeNumeric(Object raw, ConditionFieldType type, String label) {
        String error = type == ConditionFieldType.AMOUNT ? "金额格式异常" : "数字格式异常";
        if (raw instanceof String text && text.trim().isEmpty()) {
            return null;
        }
        BigDecimal decimal;
        if (raw instanceof BigDecimal value) {
            decimal = value;
        } else if (raw instanceof Number number) {
            try {
                decimal = new BigDecimal(number.toString());
            } catch (NumberFormatException invalid) {
                throw new BusinessException(201, error + "：字段[" + label + "]");
            }
        } else if (raw instanceof String text) {
            try {
                decimal = new BigDecimal(text.trim());
            } catch (NumberFormatException invalid) {
                throw new BusinessException(201, error + "：字段[" + label + "]");
            }
        } else {
            throw new BusinessException(201, error + "：字段[" + label + "]");
        }
        if (!ConditionOperatorMatcher.fitsPlainNumber(decimal)) {
            throw new BusinessException(201, error + "：字段[" + label + "]");
        }
        return decimal.toPlainString();
    }

    private static Object normalizeDate(Object raw, String label) {
        if (raw instanceof LocalDate date) {
            return date.toString();
        }
        if (raw instanceof String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            try {
                return LocalDate.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE).toString();
            } catch (DateTimeParseException invalid) {
                throw new BusinessException(201, "日期格式异常：字段[" + label + "]");
            }
        }
        throw new BusinessException(201, "日期格式异常：字段[" + label + "]");
    }

    private static Object normalizeBoolean(Object raw, String label) {
        if (raw instanceof Boolean bool) {
            return bool;
        }
        if (raw instanceof String text) {
            String normalized = text.trim();
            if (normalized.isEmpty()) {
                return null;
            }
            if ("true".equalsIgnoreCase(normalized)) {
                return true;
            }
            if ("false".equalsIgnoreCase(normalized)) {
                return false;
            }
        }
        throw new BusinessException(201, "布尔格式异常：字段[" + label + "]");
    }

    private static Object normalizeMultiOption(Object raw, String label) {
        if (raw instanceof String text && text.trim().isEmpty()) {
            return null;
        }
        List<Object> items = new ArrayList<>();
        if (raw instanceof Collection<?> collection) {
            items.addAll(collection);
        } else if (raw.getClass().isArray()) {
            int length = Array.getLength(raw);
            for (int i = 0; i < length; i++) {
                items.add(Array.get(raw, i));
            }
        } else {
            throw new BusinessException(201, "多选格式异常：字段[" + label + "]");
        }
        List<String> values = new ArrayList<>();
        for (Object item : items) {
            if (item == null) {
                continue;
            }
            if (!(item instanceof String || item instanceof Number || item instanceof Boolean)) {
                throw new BusinessException(201, "多选格式异常：字段[" + label + "]");
            }
            String value = String.valueOf(item).trim();
            if (!value.isEmpty()) {
                values.add(value);
            }
        }
        return List.copyOf(values);
    }

    private static Object normalizeText(Object raw, String label) {
        if (raw instanceof String text) {
            return text.trim().isEmpty() ? null : text;
        }
        if (raw instanceof Number || raw instanceof Boolean) {
            return String.valueOf(raw);
        }
        throw new BusinessException(201, "条件字段[" + label + "]取值异常");
    }

    private static Object normalizeId(Object raw, String label) {
        if (!(raw instanceof String || raw instanceof Number)) {
            throw new BusinessException(201, "条件字段[" + label + "]取值异常");
        }
        String trimmed = String.valueOf(raw).trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            long id = Long.parseLong(trimmed);
            if (id <= 0) {
                throw new NumberFormatException();
            }
            return Long.toString(id);
        } catch (NumberFormatException invalid) {
            throw new BusinessException(201, "条件字段[" + label + "]取值异常");
        }
    }

    /** 引擎变量：快照 JSON 是服务端写入的唯一判断依据，客户端不能指定路径。 */
    public static Map<String, Object> engineVariable(String snapshotJson) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put(ConditionSnapshot.ENGINE_VARIABLE, snapshotJson);
        return variables;
    }

    private void addSystemFields(Map<String, ConditionSnapshot.Field> fields, SysUser applicant) {
        Long applicantId = applicant == null ? null : applicant.getId();
        Long deptId = null;
        if (applicantId != null) {
            SysUser alive = orgReadRepository.findAliveUserById(applicantId).orElse(null);
            deptId = alive != null ? alive.getDeptId() : applicant.getDeptId();
        }
        // 保留系统字段无条件覆盖：值只来自服务端解析的申请人/部门，客户端提交的同名字段无效。
        fields.put(ConditionSnapshot.APPLICANT_ID_FIELD, new ConditionSnapshot.Field(
                ConditionSnapshot.APPLICANT_ID_FIELD, "申请人", ConditionFieldType.USER,
                applicantId == null ? null : String.valueOf(applicantId)));
        fields.put(ConditionSnapshot.APPLICANT_DEPT_ID_FIELD, new ConditionSnapshot.Field(
                ConditionSnapshot.APPLICANT_DEPT_ID_FIELD, "申请部门", ConditionFieldType.DEPT,
                deptId == null ? null : String.valueOf(deptId)));
    }

    private static Object formFieldValue(JsonNode formData, ConditionFieldDefinition definition) {
        if (formData == null || !formData.has(definition.field())) {
            return null;
        }
        return scalarValue(formData.get(definition.field()));
    }

    private static Object scalarValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            return node.asText();
        }
        if (node.isNumber()) {
            // 数值用原样十进制文本保存，判断时走 BigDecimal，不经过 double。
            return node.asText();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonNode item : node) {
                list.add(scalarValue(item));
            }
            return list;
        }
        return node.toString();
    }

    private static JsonNode formDataNode(String formValues) {
        if (!StringUtils.hasText(formValues)) {
            return null;
        }
        try {
            JsonNode root = MAPPER.readTree(formValues);
            JsonNode formData = root == null ? null : root.get("formData");
            return formData != null && formData.isObject() ? formData : null;
        } catch (Exception ignored) {
            return null;
        }
    }
}
