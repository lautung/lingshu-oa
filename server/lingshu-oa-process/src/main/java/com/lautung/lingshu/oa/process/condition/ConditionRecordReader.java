package com.lautung.lingshu.oa.process.condition;

import com.lautung.lingshu.oa.common.result.ResultCodeEnum;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.framework.observability.SensitiveDataMasker;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessConditionRecord;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.membership.ApprovalMembership;
import com.lautung.lingshu.oa.process.membership.ApprovalMembershipResolver;
import com.lautung.lingshu.oa.process.repository.OaProcessConditionRecordRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateDefRepository;
import com.lautung.lingshu.oa.vo.process.ConditionBranchEvaluationVo;
import com.lautung.lingshu.oa.vo.process.ConditionFieldValueVo;
import com.lautung.lingshu.oa.vo.process.ConditionRecordVo;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 条件判断记录的读取与历史解释（#580，ADR 0094）：
 * <ul>
 *   <li>读取前核验审批成员资格（{@link ApprovalMembership#canRead()}），无权返回 403；</li>
 *   <li>只返回参与判断的字段，按仓库脱敏约定遮蔽敏感值（手机号、身份证号、凭据/联系方式类字段）；</li>
 *   <li>版本状态（当前生效/历史）按读取时模板当前版本计算，记录里的版本号、分支、字段值与
 *       判断时间不随模板改版改写；旧审批无记录返回空列表，不虚构判断依据。</li>
 * </ul>
 */
@Component
public class ConditionRecordReader {

    private static final String CURRENT = "CURRENT";
    private static final String HISTORICAL = "HISTORICAL";
    private static final String UNKNOWN = "UNKNOWN";
    private static final List<String> SENSITIVE_KEYWORDS = List.of(
            "phone", "mobile", "telephone", "tel", "手机", "电话", "联系方式",
            "idcard", "id_card", "identity", "身份证", "证件", "护照",
            "bank", "银行卡", "email", "邮箱", "address", "住址",
            "password", "密码", "secret", "token", "密钥");

    private final OaProcessConditionRecordRepository recordRepository;
    private final OaProcessTemplateDefRepository templateDefRepository;
    private final ApprovalMembershipResolver membershipResolver;

    public ConditionRecordReader(
            OaProcessConditionRecordRepository recordRepository,
            OaProcessTemplateDefRepository templateDefRepository,
            ApprovalMembershipResolver membershipResolver) {
        this.recordRepository = recordRepository;
        this.templateDefRepository = templateDefRepository;
        this.membershipResolver = membershipResolver;
    }

    /** 按查看者读取某审批的条件判断记录；必须通过审批成员资格核验。 */
    public List<ConditionRecordVo> readForViewer(SysUser viewer, Process process) {
        if (viewer == null || process == null || process.getId() == null) {
            throw new BusinessException(ResultCodeEnum.FORBIDDEN);
        }
        ApprovalMembership membership = membershipResolver.resolve(viewer, process);
        if (!membership.canRead()) {
            throw new BusinessException(ResultCodeEnum.FORBIDDEN);
        }
        return present(recordRepository.listByProcessId(process.getId()));
    }

    private List<ConditionRecordVo> present(List<ProcessConditionRecord> records) {
        if (records == null || records.isEmpty()) {
            return List.of();
        }
        List<ConditionRecordVo> views = new ArrayList<>(records.size());
        for (ProcessConditionRecord record : records) {
            views.add(toVo(record));
        }
        return views;
    }

    private ConditionRecordVo toVo(ProcessConditionRecord record) {
        ConditionRecordVo vo = new ConditionRecordVo();
        vo.setId(record.getId());
        vo.setProcessId(record.getProcessId());
        vo.setTemplateVersionId(record.getTemplateVersionId());
        vo.setTemplateDefinitionId(record.getTemplateDefinitionId());
        vo.setTemplateVersionNo(record.getTemplateVersionNo());
        vo.setTemplateName(record.getTemplateName());
        vo.setVersionLabel(record.getTemplateVersionNo() == null
                ? null : "V" + record.getTemplateVersionNo());
        applyVersionState(vo, record);
        vo.setConditionNodeId(record.getConditionNodeId());
        vo.setConditionNodeName(record.getConditionNodeName());
        vo.setFields(presentFields(ConditionRecordJson.readFields(record.getFieldValues())));
        vo.setSelectedBranchId(record.getSelectedBranchId());
        vo.setSelectedBranchName(record.getSelectedBranchName());
        boolean defaultBranch = record.getDefaultBranch() != null && record.getDefaultBranch() == 1;
        vo.setDefaultBranch(defaultBranch);
        vo.setHitBranchLabel(defaultBranch
                ? "默认分支"
                : (StringUtils.hasText(record.getSelectedBranchName())
                        ? record.getSelectedBranchName() : record.getSelectedBranchId()));
        vo.setEvaluations(presentEvaluations(
                ConditionRecordJson.readEvaluations(record.getEvaluations())));
        vo.setDecidedAt(record.getDecidedAt());
        return vo;
    }

    private void applyVersionState(ConditionRecordVo vo, ProcessConditionRecord record) {
        if (record.getTemplateVersionId() == null) {
            vo.setVersionState(UNKNOWN);
            vo.setVersionStateLabel("版本未知");
            return;
        }
        ProcessTemplateDef def = record.getTemplateDefinitionId() == null
                ? null : templateDefRepository.getById(record.getTemplateDefinitionId());
        if (def != null && Objects.equals(def.getCurrentVersionId(), record.getTemplateVersionId())) {
            vo.setVersionState(CURRENT);
            vo.setVersionStateLabel("当前生效版本");
            return;
        }
        vo.setVersionState(HISTORICAL);
        vo.setVersionStateLabel("历史版本");
    }

    private static List<ConditionFieldValueVo> presentFields(List<ConditionRecordJson.FieldValue> fields) {
        List<ConditionFieldValueVo> views = new ArrayList<>(fields.size());
        for (ConditionRecordJson.FieldValue field : fields) {
            ConditionFieldValueVo vo = new ConditionFieldValueVo();
            vo.setField(field.field());
            vo.setLabel(field.label());
            vo.setType(field.type());
            boolean sensitive = isSensitiveField(field.field(), field.label(), field.type());
            MaskedValue masked = maskValue(field.value(), sensitive);
            vo.setValue(masked.value());
            vo.setMasked(masked.masked());
            views.add(vo);
        }
        return views;
    }

    private static List<ConditionBranchEvaluationVo> presentEvaluations(
            List<ConditionRecordJson.BranchResult> evaluations) {
        List<ConditionBranchEvaluationVo> views = new ArrayList<>(evaluations.size());
        for (ConditionRecordJson.BranchResult evaluation : evaluations) {
            ConditionBranchEvaluationVo vo = new ConditionBranchEvaluationVo();
            vo.setBranchId(evaluation.branchId());
            vo.setBranchName(evaluation.branchName());
            vo.setMatched(evaluation.matched());
            views.add(vo);
        }
        return views;
    }

    private static boolean isSensitiveField(String field, String label, String type) {
        if (StringUtils.hasText(field)
                && (SensitiveDataMasker.isSensitiveField(field) || SensitiveDataMasker.isPhoneField(field))) {
            return true;
        }
        String normalized = ((field == null ? "" : field) + " " + (label == null ? "" : label))
                .toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "");
        for (String keyword : SENSITIVE_KEYWORDS) {
            if (normalized.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private record MaskedValue(Object value, boolean masked) {
    }

    private static MaskedValue maskValue(Object raw, boolean sensitiveField) {
        if (raw == null) {
            return new MaskedValue(null, false);
        }
        if (raw instanceof List<?> list) {
            List<Object> maskedItems = new ArrayList<>(list.size());
            boolean anyMasked = false;
            for (Object item : list) {
                MaskedValue itemValue = maskScalar(item, sensitiveField);
                maskedItems.add(itemValue.value());
                anyMasked |= itemValue.masked();
            }
            return new MaskedValue(List.copyOf(maskedItems), anyMasked);
        }
        return maskScalar(raw, sensitiveField);
    }

    private static MaskedValue maskScalar(Object raw, boolean sensitiveField) {
        if (raw == null) {
            return new MaskedValue(null, false);
        }
        if (raw instanceof Boolean || raw instanceof Number) {
            if (!sensitiveField) {
                return new MaskedValue(raw, false);
            }
            String text = String.valueOf(raw);
            String masked = SensitiveDataMasker.maskText(text);
            return new MaskedValue(masked.equals(text) ? SensitiveDataMasker.MASKED : masked, true);
        }
        String text = String.valueOf(raw);
        String masked = SensitiveDataMasker.maskText(text);
        if (sensitiveField) {
            return new MaskedValue(masked.equals(text) ? SensitiveDataMasker.MASKED : masked, true);
        }
        if (!masked.equals(text)) {
            return new MaskedValue(masked, true);
        }
        return new MaskedValue(raw, false);
    }
}
