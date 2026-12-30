package com.lautung.lingshu.oa.process.service.impl;

import com.lautung.lingshu.oa.model.process.ProcessApproverRule;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.vo.process.BusinessTemplateBindingVo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 审批模板只读投影装配（review #587 从 OaProcessTemplateServiceImpl 抽出）：模板层信息
 * 附加、版本摘要装配、发起页最小字段视图与业务绑定 VO；纯投影，不触库、不改写业务状态。
 */
final class TemplateSummaryAssembler {

    static final String PURPOSE_REVIEW_MESSAGE = "模板用途或版本关系无法确认，请核实";

    private TemplateSummaryAssembler() {
    }

    static ProcessTemplate initiationView(ProcessTemplate source) {
        ProcessTemplate view = new ProcessTemplate();
        view.setId(source.getId());
        view.setTemplateId(source.getTemplateId());
        view.setVersionNo(source.getVersionNo());
        view.setName(source.getName());
        view.setIconUrl(source.getIconUrl());
        view.setProcessTypeId(source.getProcessTypeId());
        view.setProcessTypeName(source.getProcessTypeName());
        view.setDescription(source.getDescription());
        view.setFormProps(source.getFormProps());
        view.setFormOptions(source.getFormOptions());
        view.setStatus(source.getStatus());
        view.setCurrentVersion(source.getCurrentVersion());
        view.setTemplateCurrentVersionId(source.getTemplateCurrentVersionId());
        view.setAvailableForInitiation(source.getAvailableForInitiation());
        view.setAvailabilityMessage(source.getAvailabilityMessage());
        return view;
    }

    static void attachTemplateInfo(
            ProcessTemplate template, ProcessTemplateDef def, List<ProcessTemplate> versions) {
        String purpose = def == null
                ? ApprovalTemplateSupport.用途_待核实 : def.getPurpose();
        template.setTemplatePurpose(purpose);
        template.setTemplateBusinessType(def == null ? null : def.getBusinessType());
        template.setTemplateEnabled(def == null || ApprovalTemplateSupport.isEnabled(def.getEnabled()));
        template.setTemplateCurrentVersionId(def == null ? null : def.getCurrentVersionId());
        template.setCurrentVersion(def != null && Objects.equals(template.getId(), def.getCurrentVersionId()));
        boolean review = def == null || ApprovalTemplateSupport.isUnknownPurpose(purpose);
        template.setPurposeReviewRequired(review);
        template.setPurposeReviewMessage(review ? PURPOSE_REVIEW_MESSAGE : null);
        template.setPurposeLocked(TemplatePurposePolicy.isPurposeLocked(def));
        template.setVersions(versions);
    }

    static List<ProcessTemplate> summarize(
            List<ProcessTemplate> versions,
            ProcessTemplateDef def,
            Map<Long, List<ProcessApproverRule>> rulesByVersion) {
        Map<Long, List<ProcessApproverRule>> rules = rulesByVersion == null ? Map.of() : rulesByVersion;
        List<ProcessTemplate> summaries = new ArrayList<>(versions.size());
        for (ProcessTemplate version : versions) {
            ProcessTemplate summary = new ProcessTemplate();
            summary.setId(version.getId());
            summary.setTemplateId(version.getTemplateId());
            summary.setVersionNo(version.getVersionNo());
            summary.setProcessSource(version.getProcessSource());
            summary.setDesignDefinition(version.getDesignDefinition());
            summary.setName(version.getName());
            summary.setIconUrl(version.getIconUrl());
            summary.setProcessTypeId(version.getProcessTypeId());
            summary.setDescription(version.getDescription());
            summary.setFormProps(version.getFormProps());
            summary.setFormOptions(version.getFormOptions());
            summary.setStatus(version.getStatus());
            summary.setProcessDefinitionKey(version.getProcessDefinitionKey());
            summary.setProcessDefinitionPath(version.getProcessDefinitionPath());
            summary.setRestoredFromVersionId(version.getRestoredFromVersionId());
            summary.setRestoredFromVersionNo(version.getRestoredFromVersionNo());
            summary.setPublishSchedule(version.getPublishSchedule());
            summary.setApproverRules(version.getId() == null
                    ? List.of() : rules.getOrDefault(version.getId(), List.of()));
            summary.setCreateTime(version.getCreateTime());
            summary.setUpdateTime(version.getUpdateTime());
            attachTemplateInfo(summary, def, List.of());
            summaries.add(summary);
        }
        return summaries;
    }

    /** 业务绑定行 → 展示 VO（模板层缺失时按未启用展示）。 */
    static BusinessTemplateBindingVo toBindingVo(
            String businessType, Long templateId, ProcessTemplateDef def) {
        BusinessTemplateBindingVo vo = new BusinessTemplateBindingVo();
        vo.setBusinessType(businessType);
        vo.setTemplateId(templateId);
        if (def != null) {
            vo.setTemplateName(def.getName());
            vo.setCurrentVersionId(def.getCurrentVersionId());
            vo.setEnabled(ApprovalTemplateSupport.isEnabled(def.getEnabled()));
        } else {
            vo.setEnabled(false);
        }
        return vo;
    }

}
