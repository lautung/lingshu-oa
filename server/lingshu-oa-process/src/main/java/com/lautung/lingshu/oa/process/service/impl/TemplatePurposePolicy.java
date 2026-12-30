package com.lautung.lingshu.oa.process.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallbackRegistry;

import java.util.Objects;

/**
 * 模板用途校验与变更策略（review #587 从 OaProcessTemplateServiceImpl 抽出）：用途值域、
 * 业务类型匹配、首次发布后锁定与保存请求用途应用；只做领域判定与对象赋值，不触库。
 */
final class TemplatePurposePolicy {

    static final String PURPOSE_LOCKED_MESSAGE = "首次发布后模板用途固定，不能修改";

    private TemplatePurposePolicy() {
    }

    /** 应用保存请求中显式给出的用途；返回是否发生变化（调用方据此决定是否写用途列）。 */
    static boolean applyRequestedPurpose(
            ProcessTemplateDef def,
            ProcessTemplate updated,
            BusinessApprovalCallbackRegistry callbackRegistry) {
        String rawPurpose = trimToNull(updated.getTemplatePurpose());
        String rawBusinessType = trimToNull(updated.getTemplateBusinessType());
        if (rawPurpose == null || ApprovalTemplateSupport.isUnknownPurpose(rawPurpose)) {
            if (rawBusinessType != null) {
                throw new BusinessException(201, "选择业务类型前请先选择模板用途");
            }
            return false;
        }
        String purpose = requirePurpose(rawPurpose);
        String businessType = validateBusinessTypeForPurpose(
                purpose, updated.getTemplateBusinessType(), callbackRegistry);
        if (Objects.equals(def.getPurpose(), purpose)
                && Objects.equals(def.getBusinessType(), businessType)) {
            return false;
        }
        if (isPurposeLocked(def)) {
            throw new BusinessException(201, PURPOSE_LOCKED_MESSAGE);
        }
        def.setPurpose(purpose);
        def.setBusinessType(businessType);
        return true;
    }

    static boolean isPurposeLocked(ProcessTemplateDef def) {
        return def != null
                && !ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose())
                && def.getCurrentVersionId() != null;
    }

    static String requirePurpose(String raw) {
        String purpose = trimToNull(raw);
        if (purpose == null) {
            throw new BusinessException(201, "模板用途不能为空");
        }
        if (!ApprovalTemplateSupport.isGenericPurpose(purpose)
                && !ApprovalTemplateSupport.isBusinessPurpose(purpose)) {
            throw new BusinessException(201, "模板用途无效，只能选择通用审批或业务单据审批");
        }
        return purpose;
    }

    static String validateBusinessTypeForPurpose(
            String purpose,
            String rawBusinessType,
            BusinessApprovalCallbackRegistry callbackRegistry) {
        String businessType = trimToNull(rawBusinessType);
        if (ApprovalTemplateSupport.isBusinessPurpose(purpose)) {
            if (businessType == null) {
                throw new BusinessException(201, "业务单据审批必须指定业务类型");
            }
            if (businessType.length() > 64) {
                throw new BusinessException(201, "业务类型过长");
            }
            if (callbackRegistry.get(businessType) == null) {
                throw new BusinessException(201, "业务类型无效");
            }
            return businessType;
        }
        if (businessType != null) {
            throw new BusinessException(201, "通用审批不能指定业务类型");
        }
        return null;
    }

    static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
