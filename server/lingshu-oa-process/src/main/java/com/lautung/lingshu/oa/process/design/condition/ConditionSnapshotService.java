package com.lautung.lingshu.oa.process.design.condition;

import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 发起事务内构建条件字段快照（ADR 0094）：通用表单取值 + 申请部门/申请人 +
 * 业务字段提供方值，一次性固定在 {@code oa_process.condition_snapshot} 并交给引擎。
 * 业务字段只信服务端提供方，不接受客户端提交的判断结果或路径。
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
            Object value = validateNumericValue(formFieldValue(formData, definition), definition);
            fields.put(definition.field(), new ConditionSnapshot.Field(
                    definition.field(), definition.displayName(), definition.type(), value));
        }
        BusinessConditionContext context = new BusinessConditionContext(
                applicant == null ? null : applicant.getId(), businessType, businessId, formValues);
        Map<String, Object> providedValues = providerRegistry.valuesFor(context);
        for (ConditionFieldDefinition definition : catalog) {
            if (!providedValues.containsKey(definition.field())) {
                continue;
            }
            Object value = validateNumericValue(
                    normalizeValue(providedValues.get(definition.field()), definition.type()), definition);
            fields.put(definition.field(), new ConditionSnapshot.Field(
                    definition.field(), definition.displayName(), definition.type(), value));
        }
        addSystemFields(fields, applicant);
        return new ConditionSnapshot(fields).toJson();
    }

    /**
     * 金额/数字在发起时即校验格式（校验先于写）：可选空值允许，非法值 201 明确失败，
     * 绝不把异常金额冻结进快照后落入默认分支。
     */
    private static Object validateNumericValue(Object value, ConditionFieldDefinition definition) {
        if (value == null || !definition.type().numeric()) {
            return value;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return value;
        }
        try {
            new BigDecimal(text);
        } catch (NumberFormatException invalid) {
            String error = definition.type() == ConditionFieldType.AMOUNT ? "金额格式异常" : "数字格式异常";
            throw new com.lautung.lingshu.oa.framework.config.exception.BusinessException(
                    201, error + "：字段[" + definition.displayName() + "]");
        }
        return value;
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
        fields.putIfAbsent(ConditionSnapshot.APPLICANT_ID_FIELD, new ConditionSnapshot.Field(
                ConditionSnapshot.APPLICANT_ID_FIELD, "申请人", ConditionFieldType.USER,
                applicantId == null ? null : String.valueOf(applicantId)));
        fields.putIfAbsent(ConditionSnapshot.APPLICANT_DEPT_ID_FIELD, new ConditionSnapshot.Field(
                ConditionSnapshot.APPLICANT_DEPT_ID_FIELD, "申请部门", ConditionFieldType.DEPT,
                deptId == null ? null : String.valueOf(deptId)));
    }

    private static Object formFieldValue(JsonNode formData, ConditionFieldDefinition definition) {
        if (formData == null || !formData.has(definition.field())) {
            return null;
        }
        JsonNode node = formData.get(definition.field());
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
        return node.toString();
    }

    private static Object normalizeValue(Object raw, ConditionFieldType type) {
        if (raw == null) {
            return null;
        }
        if (type != null && type.numeric()) {
            if (raw instanceof BigDecimal decimal) {
                return decimal.toPlainString();
            }
            if (raw instanceof Number number) {
                return number.toString();
            }
            return String.valueOf(raw);
        }
        return raw;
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
