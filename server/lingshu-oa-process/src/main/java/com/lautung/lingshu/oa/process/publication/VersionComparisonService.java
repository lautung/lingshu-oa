package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshotService;
import com.lautung.lingshu.oa.process.repository.OaBusinessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateDefRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.vo.process.VersionDiffVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 任意两个可视化版本的结构化差异对比（#606，审批二期 P6b，ADR 0103）。
 *
 * <p>只读入口：按模板层核对两个版本归属同一模板且均为可视化来源，合并两个版本的条件字段目录
 * 后委托 {@link VersionDiffService} 输出业务语义差异（节点、并行结构、条件阈值、审批人规则、
 * 审批方式、办理时限、自审与备用审批人、表单字段与必填性）。不修改任何版本、发布记录或
 * 在途审批，权限与模板读取一致（页面授予即可）。
 */
@Service
public class VersionComparisonService {

    private final OaProcessTemplateRepository templateRepository;
    private final OaProcessTemplateDefRepository templateDefRepository;
    private final OaBusinessTemplateRepository businessTemplateRepository;
    private final ConditionSnapshotService conditionSnapshotService;
    private final VersionDiffService versionDiffService;

    public VersionComparisonService(
            OaProcessTemplateRepository templateRepository,
            OaProcessTemplateDefRepository templateDefRepository,
            OaBusinessTemplateRepository businessTemplateRepository,
            ConditionSnapshotService conditionSnapshotService,
            VersionDiffService versionDiffService) {
        this.templateRepository = templateRepository;
        this.templateDefRepository = templateDefRepository;
        this.businessTemplateRepository = businessTemplateRepository;
        this.conditionSnapshotService = conditionSnapshotService;
        this.versionDiffService = versionDiffService;
    }

    /** 只读比较同一模板的任意两个可视化版本；校验失败抛 201。 */
    @Transactional(readOnly = true)
    public VersionDiffVo compare(Long templateId, Long baselineVersionId, Long candidateVersionId) {
        if (templateId == null || baselineVersionId == null || candidateVersionId == null) {
            throw new BusinessException(201, "请选择要比较的两个版本");
        }
        ProcessTemplate baseline = templateRepository.getById(baselineVersionId);
        if (baseline == null) {
            throw new BusinessException(201, "基线版本不存在");
        }
        ProcessTemplate candidate = templateRepository.getById(candidateVersionId);
        if (candidate == null) {
            throw new BusinessException(201, "对比版本不存在");
        }
        if (!Objects.equals(templateId, baseline.getTemplateId())
                || !Objects.equals(templateId, candidate.getTemplateId())) {
            throw new BusinessException(201, "所选版本不属于当前模板");
        }
        if (!ApprovalTemplateSupport.来源_可视化.equals(baseline.getProcessSource())
                || !ApprovalTemplateSupport.来源_可视化.equals(candidate.getProcessSource())) {
            throw new BusinessException(201, "仅支持比较可视化版本");
        }
        return versionDiffService.diff(baseline, candidate, mergedCatalog(baseline, candidate));
    }

    private List<ConditionFieldDefinition> mergedCatalog(ProcessTemplate baseline,
                                                        ProcessTemplate candidate) {
        ProcessTemplateDef def = candidate.getTemplateId() == null ? null
                : templateDefRepository.getById(candidate.getTemplateId());
        String businessType = ApprovalTemplateSupport.resolveBusinessType(
                candidate, def, businessTemplateRepository.listAll());
        Map<String, ConditionFieldDefinition> merged = new LinkedHashMap<>();
        addCatalog(merged, conditionSnapshotService.catalogFor(baseline, businessType));
        addCatalog(merged, conditionSnapshotService.catalogFor(candidate, businessType));
        return new ArrayList<>(merged.values());
    }

    private static void addCatalog(Map<String, ConditionFieldDefinition> merged,
                                   List<ConditionFieldDefinition> catalog) {
        if (catalog == null) {
            return;
        }
        for (ConditionFieldDefinition field : catalog) {
            if (field != null && field.field() != null) {
                merged.put(field.field(), field);
            }
        }
    }
}
