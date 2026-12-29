package com.lautung.lingshu.oa.process.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.OaBusinessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessApproverRule;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.model.process.ProcessTemplatePublication;
import com.lautung.lingshu.oa.model.process.ProcessType;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.TemplateInitiationPolicy;
import com.lautung.lingshu.oa.process.TemplateInitiationPolicy.Channel;
import com.lautung.lingshu.oa.process.TemplateInitiationPolicy.Verdict;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallbackRegistry;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition;
import com.lautung.lingshu.oa.process.design.VisualBpmnGenerator;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldCatalog;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldProviderRegistry;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import com.lautung.lingshu.oa.process.deployment.ProcessDeploymentEngine;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.publication.ConditionSidecar;
import com.lautung.lingshu.oa.process.publication.BpmnUserTasks;
import com.lautung.lingshu.oa.process.publication.PublicationVerifier;
import com.lautung.lingshu.oa.process.publication.PublishCheckService;
import com.lautung.lingshu.oa.process.repository.OaBusinessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateDefRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplatePublicationRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.service.OaProcessApproverRuleService;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.process.service.OaProcessTypeService;
import com.lautung.lingshu.oa.vo.process.BusinessTemplateBindingVo;
import com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo;
import com.lautung.lingshu.oa.vo.process.PublishCheckVo;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OaProcessTemplateServiceImpl implements OaProcessTemplateService {

    private static final String PURPOSE_REVIEW_MESSAGE = "模板用途或版本关系无法确认，请核实";
    private static final String PURPOSE_LOCKED_MESSAGE = "首次发布后模板用途固定，不能修改";
    private static final String PURPOSE_REQUIRED_FOR_PUBLISH = "请先确认模板用途，再发布";

    private final OaProcessTemplateRepository templateRepository;
    private final OaProcessTypeService processTypeService;
    private final OaProcessTemplatePublicationRepository publicationRepository;
    private final ProcessDefinitionStorage processDefinitionStorage;
    private final ProcessDeploymentEngine deploymentEngine;
    private final PublicationVerifier publicationVerifier;
    private final OaProcessApproverRuleService approverRuleService;
    private final OaBusinessTemplateRepository businessTemplateRepository;
    private final OaProcessTemplateDefRepository templateDefRepository;
    private final BusinessApprovalCallbackRegistry callbackRegistry;
    private final ConditionFieldProviderRegistry conditionFieldProviderRegistry;
    private final PublishCheckService publishCheckService;

    public OaProcessTemplateServiceImpl(
            OaProcessTemplateRepository templateRepository,
            OaProcessTypeService processTypeService,
            OaProcessTemplatePublicationRepository publicationRepository,
            ProcessDefinitionStorage processDefinitionStorage,
            ProcessDeploymentEngine deploymentEngine,
            PublicationVerifier publicationVerifier,
            OaProcessApproverRuleService approverRuleService,
            OaBusinessTemplateRepository businessTemplateRepository,
            OaProcessTemplateDefRepository templateDefRepository,
            BusinessApprovalCallbackRegistry callbackRegistry,
            ConditionFieldProviderRegistry conditionFieldProviderRegistry,
            PublishCheckService publishCheckService) {
        this.templateRepository = templateRepository;
        this.processTypeService = processTypeService;
        this.publicationRepository = publicationRepository;
        this.processDefinitionStorage = processDefinitionStorage;
        this.deploymentEngine = deploymentEngine;
        this.publicationVerifier = publicationVerifier;
        this.approverRuleService = approverRuleService;
        this.businessTemplateRepository = businessTemplateRepository;
        this.templateDefRepository = templateDefRepository;
        this.callbackRegistry = callbackRegistry;
        this.conditionFieldProviderRegistry = conditionFieldProviderRegistry;
        this.publishCheckService = publishCheckService;
    }

    @Override
    public IPage<ProcessTemplate> findPage(Page<ProcessTemplate> pageParam) {
        IPage<ProcessTemplate> page = templateRepository.pageAll(pageParam);
        List<ProcessTemplate> records = page.getRecords();
        if (!records.isEmpty()) {
            Map<Long, ProcessType> types = processTypeService.findByIds(processTypeIds(records));
            Map<Long, ProcessTemplateDef> defs = defsByTemplateId(records);
            Map<Long, List<ProcessTemplate>> versionsByTemplate = versionsByTemplateId(records);
            Map<Long, List<ProcessApproverRule>> rulesByVersion = rulesByVersion(
                    versionsByTemplate.values().stream()
                            .flatMap(List::stream)
                            .collect(Collectors.toList()));
            for (ProcessTemplate template : records) {
                ProcessType type = template.getProcessTypeId() == null
                        ? null : types.get(template.getProcessTypeId());
                if (type != null) template.setProcessTypeName(type.getName());
                ProcessTemplateDef def = defFor(defs, template);
                List<ProcessTemplate> versions = template.getTemplateId() == null
                        ? List.of() : versionsByTemplate.getOrDefault(template.getTemplateId(), List.of());
                attachTemplateInfo(template, def, summarize(versions, def, rulesByVersion));
            }
            applyListingAvailability(records, defs, boundTemplateIds());
        }
        return page;
    }

    @Override
    public ProcessTemplate read(Long id) {
        ProcessTemplate template = templateRepository.getById(id);
        if (template == null) return null;
        ProcessTemplateDef def = loadDef(template);
        List<ProcessTemplate> versions = template.getTemplateId() == null
                ? List.of()
                : templateRepository.listByTemplateId(template.getTemplateId());
        Map<Long, List<ProcessApproverRule>> rules = rulesByVersion(versions);
        attachTemplateInfo(template, def, summarize(versions, def, rules));
        template.setApproverRules(template.getId() == null
                ? List.of() : rules.getOrDefault(template.getId(), List.of()));
        if (template.getProcessTypeId() != null) {
            ProcessType type = processTypeService.findById(template.getProcessTypeId());
            if (type != null) template.setProcessTypeName(type.getName());
        }
        addAvailability(template, def);
        return template;
    }

    @Override
    public ProcessTemplate readForInitiation(Long id) {
        ProcessTemplate template = read(id);
        if (template == null || !ApprovalTemplateSupport.canInitiate(template.getStatus())) {
            return null;
        }
        return initiationView(template);
    }

    /** 发起页字段白名单：不含 versions/designDefinition/approverRules 与未发布/历史内容。 */
    private static ProcessTemplate initiationView(ProcessTemplate source) {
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

    @Override
    public ProcessTemplateDetailVo readTemplate(Long templateId) {
        ProcessTemplateDef def = resolveDef(templateId);
        if (def == null) return null;
        ProcessTemplateDetailVo vo = new ProcessTemplateDetailVo();
        vo.setId(def.getId());
        vo.setName(def.getName());
        vo.setIconUrl(def.getIconUrl());
        vo.setProcessTypeId(def.getProcessTypeId());
        vo.setDescription(def.getDescription());
        String purpose = def.getPurpose() == null
                ? ApprovalTemplateSupport.用途_待核实 : def.getPurpose();
        vo.setPurpose(purpose);
        vo.setBusinessType(def.getBusinessType());
        vo.setEnabled(ApprovalTemplateSupport.isEnabled(def.getEnabled()));
        vo.setCurrentVersionId(def.getCurrentVersionId());
        boolean review = ApprovalTemplateSupport.isUnknownPurpose(purpose);
        vo.setPurposeReviewRequired(review);
        vo.setPurposeReviewMessage(review ? PURPOSE_REVIEW_MESSAGE : null);
        vo.setPurposeLocked(isPurposeLocked(def));
        List<ProcessTemplate> versions = templateRepository.listByTemplateId(def.getId());
        List<ProcessTemplate> summaries = summarize(versions, def, rulesByVersion(versions));
        Set<Long> boundTemplateIds = boundTemplateIds();
        boolean bound = def.getId() != null && boundTemplateIds.contains(def.getId());
        for (ProcessTemplate version : summaries) {
            enrichVersionAvailability(version, def, bound);
        }
        vo.setVersions(summaries);
        vo.setUnpublishedVersionId(versions.stream()
                .filter(version -> !ApprovalTemplateSupport.canInitiate(version.getStatus()))
                .map(ProcessTemplate::getId)
                .findFirst()
                .orElse(null));
        if (def.getProcessTypeId() != null) {
            ProcessType type = processTypeService.findById(def.getProcessTypeId());
            if (type != null) vo.setProcessTypeName(type.getName());
        }
        return vo;
    }

    @Override
    public ProcessTemplate findUniquePublishedByProcessDefinitionKey(String processDefinitionKey) {
        List<ProcessTemplate> matches = templateRepository.listByDefinitionKeyAndStatus(
                processDefinitionKey, ApprovalTemplateSupport.已发布);
        if (matches.size() != 1) return null;
        ProcessTemplate template = matches.get(0);
        ProcessTemplateDef def = loadDef(template);
        attachTemplateInfo(template, def, List.of());
        boolean evidenceUsable = evidenceUsable(template);
        boolean bound = def != null && def.getId() != null
                && businessTemplateRepository.existsByProcessTemplateId(def.getId());
        Verdict verdict = TemplateInitiationPolicy.evaluate(
                template, def, evidenceUsable, bound, Channel.GENERIC, null);
        template.setAvailableForInitiation(verdict.allowed());
        template.setAvailabilityMessage(verdict.allowed() ? null : verdict.message());
        return template;
    }

    @Override
    @Transactional
    public void saveUnpublished(ProcessTemplate template) {
        if (template.getId() != null) {
            ProcessTemplate existing = templateRepository.findByIdForUpdate(template.getId())
                    .orElse(null);
            if (existing == null) throw new BusinessException(201, "审批模板不存在");
            if (!ApprovalTemplateSupport.canWrite(existing.getStatus())) {
                throw new BusinessException(201, "已发布的审批模板不能保存");
            }
            int expectedRevision = revisionOf(existing);
            if (template.getRevision() == null) {
                throw new BusinessException(201, ApprovalTemplateSupport.修订缺失);
            }
            if (!Objects.equals(template.getRevision(), expectedRevision)) {
                throw new BusinessException(201, ApprovalTemplateSupport.修订冲突);
            }
            ProcessTemplateDef def = ensureTemplateDef(existing);
            boolean purposeChanged = applyRequestedPurpose(def, template);
            template.setStatus(ApprovalTemplateSupport.未发布);
            template.setTemplateId(def.getId());
            template.setVersionNo(existing.getVersionNo() == null ? 1 : existing.getVersionNo());
            String source = existing.getProcessSource() != null
                    ? existing.getProcessSource() : template.getProcessSource();
            if (source == null) source = ApprovalTemplateSupport.来源_上传;
            if (!ApprovalTemplateSupport.isKnownProcessSource(source)) {
                throw new BusinessException(201, "流程来源无效");
            }
            template.setProcessSource(source);
            if (ApprovalTemplateSupport.来源_可视化.equals(source)) {
                if (template.getDesignDefinition() != null) {
                    validateDesignForSave(template.getDesignDefinition());
                }
            } else {
                template.setDesignDefinition(null);
            }
            if (!templateRepository.updateVersionWithRevision(template, expectedRevision)) {
                throw new BusinessException(201, ApprovalTemplateSupport.修订冲突);
            }
            syncTemplateDef(def, existing, template);
            if (purposeChanged
                    && !templateDefRepository.updatePurpose(def.getId(), def.getPurpose(), def.getBusinessType())) {
                throw new BusinessException(201, "审批模板用途写入失败");
            }
            return;
        }
        String source = template.getProcessSource();
        if (source == null) source = ApprovalTemplateSupport.来源_上传;
        if (!ApprovalTemplateSupport.isKnownProcessSource(source)) {
            throw new BusinessException(201, "流程来源无效");
        }
        String purpose = StringUtils.hasText(template.getTemplatePurpose())
                ? requirePurpose(template.getTemplatePurpose())
                : ApprovalTemplateSupport.用途_通用;
        String businessType = validateBusinessTypeForPurpose(purpose, template.getTemplateBusinessType());
        if (ApprovalTemplateSupport.来源_可视化.equals(source)) {
            validateDesignForSave(template.getDesignDefinition());
        } else {
            template.setDesignDefinition(null);
        }
        template.setStatus(ApprovalTemplateSupport.未发布);
        template.setProcessSource(source);
        template.setRevision(0);
        ProcessTemplateDef def = new ProcessTemplateDef();
        def.setName(template.getName());
        def.setIconUrl(template.getIconUrl());
        def.setProcessTypeId(template.getProcessTypeId());
        def.setDescription(template.getDescription());
        def.setPurpose(purpose);
        def.setBusinessType(businessType);
        def.setEnabled(1);
        templateDefRepository.save(def);
        template.setTemplateId(def.getId());
        template.setVersionNo(1);
        templateRepository.save(template);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessTemplate createRevision(Long templateId) {
        return createVersionFrom(templateId, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessTemplate restoreVersion(Long templateId, Long versionId) {
        if (versionId == null) {
            throw new BusinessException(201, "恢复的历史版本不能为空");
        }
        return createVersionFrom(templateId, versionId);
    }

    /**
     * 创建新的未发布版本（修订 #569 / 恢复 #570 共用）：事务内首条 DB 查询按同一全局锁序
     * （oa_process_template → oa_process_template_def）锁定该模板全部版本行，与 publish/save
     * 串行化；并发创建只允许一个进入唯一未发布槽。恢复只复制指定历史版本的已发布内容，
     * 记录恢复来源，不改写历史行与当前生效版本；校验与发布仍走正常发布流程。
     */
    private ProcessTemplate createVersionFrom(Long templateId, Long restoreVersionId) {
        if (templateId == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        Long resolvedTemplateId = templateId;
        List<ProcessTemplate> versions = templateRepository.lockByTemplateId(resolvedTemplateId);
        if (versions.isEmpty()) {
            ProcessTemplate maybeVersion = templateRepository.findByIdForUpdate(templateId).orElse(null);
            if (maybeVersion != null && maybeVersion.getTemplateId() != null) {
                resolvedTemplateId = maybeVersion.getTemplateId();
                versions = templateRepository.lockByTemplateId(resolvedTemplateId);
            }
        }
        ProcessTemplateDef def = templateDefRepository.getById(resolvedTemplateId);
        if (def == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        if (versions.stream().anyMatch(version -> ApprovalTemplateSupport.canWrite(version.getStatus()))) {
            throw new BusinessException(201, "已有未发布版本，请先编辑或删除");
        }
        ProcessTemplate source;
        if (restoreVersionId == null) {
            source = versions.stream()
                    .filter(version -> Objects.equals(version.getId(), def.getCurrentVersionId()))
                    .findFirst()
                    .orElse(null);
            if (source == null) {
                throw new BusinessException(201, "模板尚未发布生效，无法创建新版本");
            }
        } else {
            source = versions.stream()
                    .filter(version -> Objects.equals(version.getId(), restoreVersionId))
                    .findFirst()
                    .orElse(null);
            if (source == null) {
                throw new BusinessException(201, "历史版本不存在或不属于该模板");
            }
            if (!ApprovalTemplateSupport.canInitiate(source.getStatus())) {
                throw new BusinessException(201, "只能从已发布的历史版本恢复");
            }
            if (Objects.equals(source.getId(), def.getCurrentVersionId())) {
                throw new BusinessException(201, "当前生效版本无需恢复，请直接创建新版本");
            }
        }
        // 版本号跨逻辑删除行继续递增：唯一索引 (template_id, version_no) 不区分存活。
        int maxVersionNo = templateRepository.maxVersionNo(resolvedTemplateId);
        ProcessTemplate revision = copyVersionContent(
                resolvedTemplateId, source, def, maxVersionNo + 1);
        if (restoreVersionId != null) {
            revision.setRestoredFromVersionId(source.getId());
            revision.setRestoredFromVersionNo(source.getVersionNo());
        }
        // 抄送规则（oa_process_cc_rule）按流程定义 key 独立管理（ADR 0001/0093），不随复制。
        try {
            templateRepository.save(revision);
        } catch (DataIntegrityViolationException duplicateUnpublishedSlot) {
            // 唯一未发布槽（unpublished_slot）兜底并发：真实竞争在数据库层也只留一份未发布版本。
            throw new BusinessException(201, "已有未发布版本，请先编辑或删除");
        }
        approverRuleService.copyRules(source.getId(), revision.getId());
        revision.setApproverRules(approverRuleService.findRules(revision.getId()));
        attachTemplateInfo(revision, def, List.of());
        return revision;
    }

    private static ProcessTemplate copyVersionContent(
            Long templateId, ProcessTemplate source, ProcessTemplateDef def, int versionNo) {
        ProcessTemplate revision = new ProcessTemplate();
        revision.setTemplateId(templateId);
        revision.setVersionNo(versionNo);
        revision.setRevision(0);
        revision.setStatus(ApprovalTemplateSupport.未发布);
        revision.setName(source.getName() != null ? source.getName() : def.getName());
        revision.setIconUrl(source.getIconUrl() != null ? source.getIconUrl() : def.getIconUrl());
        revision.setProcessTypeId(source.getProcessTypeId() != null
                ? source.getProcessTypeId() : def.getProcessTypeId());
        revision.setDescription(source.getDescription() != null
                ? source.getDescription() : def.getDescription());
        revision.setFormProps(source.getFormProps());
        revision.setFormOptions(source.getFormOptions());
        String sourceType = source.getProcessSource() != null
                ? source.getProcessSource() : ApprovalTemplateSupport.来源_上传;
        revision.setProcessSource(sourceType);
        if (ApprovalTemplateSupport.来源_可视化.equals(sourceType)) {
            // 可视化设计定义是唯一编辑依据；自审策略等扩展字段随设计定义原样复制（预留复制点）。
            revision.setDesignDefinition(source.getDesignDefinition());
        } else {
            revision.setDesignDefinition(null);
            revision.setProcessDefinitionKey(source.getProcessDefinitionKey());
            revision.setProcessDefinitionPath(source.getProcessDefinitionPath());
        }
        return revision;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publish(Long id, Integer expectedRevision) {
        publish(id, expectedRevision, List.of(), null, DEFAULT_RELEASE_NOTE);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publish(Long id, Integer expectedRevision,
                        List<String> confirmedWarnings, Long operatorId) {
        publish(id, expectedRevision, confirmedWarnings, operatorId, DEFAULT_RELEASE_NOTE);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publish(Long id, Integer expectedRevision,
                        List<String> confirmedWarnings, Long operatorId, String releaseNote) {
        String note = trimToNull(releaseNote);
        if (note == null) {
            throw new BusinessException(201, "发布说明不能为空");
        }
        if (note.length() > 500) {
            throw new BusinessException(201, "发布说明过长");
        }
        ProcessTemplate template = templateRepository.findByIdForUpdate(id).orElse(null);
        if (template == null) throw new BusinessException(201, "审批模板不存在");
        if (!ApprovalTemplateSupport.canWrite(template.getStatus())) {
            throw new BusinessException(201, "已发布的审批模板不能再发布");
        }
        if (expectedRevision == null) {
            throw new BusinessException(201, ApprovalTemplateSupport.修订缺失);
        }
        if (!Objects.equals(expectedRevision, revisionOf(template))) {
            throw new BusinessException(201, ApprovalTemplateSupport.修订冲突);
        }
        ProcessTemplateDef def = loadDef(template);
        if (def == null || ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose())) {
            throw new BusinessException(201, PURPOSE_REQUIRED_FOR_PUBLISH);
        }
        if (ApprovalTemplateSupport.isBusinessPurpose(def.getPurpose())
                && !StringUtils.hasText(def.getBusinessType())) {
            throw new BusinessException(201, "业务单据审批必须指定业务类型");
        }
        if (ApprovalTemplateSupport.来源_可视化.equals(template.getProcessSource())) {
            PublishCheckVo check = publishCheckService.check(template, def);
            publishCheckService.assertPublishable(check, confirmedWarnings);
            publishVisual(template, expectedRevision, check, confirmedWarnings, operatorId, note);
            return;
        }
        if (!StringUtils.hasText(template.getProcessDefinitionPath())
                || !StringUtils.hasText(template.getProcessDefinitionKey())) {
            throw new BusinessException(201, "流程 zip 无法让发起成立");
        }

        String uploadedSha256;
        try {
            uploadedSha256 = processDefinitionStorage.sha256(template.getProcessDefinitionPath());
        } catch (IOException e) {
            throw new BusinessException(201, "流程 zip 不存在或无法读取");
        } catch (IllegalArgumentException e) {
            throw new BusinessException(201, "流程 zip 路径无效");
        }
        if (!processDefinitionStorage.isContentAddressedPath(template.getProcessDefinitionPath(), uploadedSha256)) {
            throw new BusinessException(201, "流程 zip 路径必须由内容摘要确定，请重新上传流程 zip");
        }

        // 发布校验（ADR 0069）：解析 BPMN userTask，验「每节点至少一个来源（规则或 assignee）」
        // 与规则目标存在且启用；解析不出 BPMN 的 zip 在这里拒绝。
        List<BpmnUserTasks.UserTaskRef> userTasks;
        try {
            userTasks = BpmnUserTasks.parse(
                    uploadedZipBytes(template.getProcessDefinitionPath()), template.getProcessDefinitionKey());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(201, e.getMessage() + "，无法发布");
        }
        List<ProcessApproverRule> rules = approverRuleService.findRules(id);
        approverRuleService.validateForPublish(userTasks, rules);

        // 发布产物（ADR 0003/0046 修订）：有规则时把规则冻结成 oa-approvers.json sidecar，
        // 与上传 zip 合成 content-addressed 发布产物，证据指向合成件；上传原件保留但不再是
        // 发布产物。无规则时发布产物就是上传原件（旧模板形状不变，监听器 no-op）。
        String artifactPath = template.getProcessDefinitionPath();
        if (!rules.isEmpty()) {
            byte[] synthesized;
            try {
                synthesized = ApproverSidecar.synthesize(
                        uploadedZipBytes(template.getProcessDefinitionPath()),
                        template.getProcessDefinitionKey(),
                        sidecarRules(rules, userTasks));
                artifactPath = processDefinitionStorage
                        .store(template.getProcessDefinitionKey() + ".zip", synthesized)
                        .processDefinitionPath();
            } catch (IOException e) {
                throw new BusinessException(201, "发布产物合成失败：流程 zip 无法读取");
            }
        }
        String artifactSha256;
        try {
            artifactSha256 = processDefinitionStorage.sha256(artifactPath);
        } catch (IOException e) {
            throw new BusinessException(201, "发布产物不存在或无法读取");
        }
        ProcessDeploymentEngine.DeploymentResult deployed = deploymentEngine.deployVerified(
                artifactPath, template.getProcessDefinitionKey(), artifactSha256);
        finishPublish(template, template.getProcessDefinitionKey(), artifactPath, deployed,
                expectedRevision, null, List.of(), operatorId, note);
    }

    private void publishVisual(ProcessTemplate template, int expectedRevision,
                               PublishCheckVo check, List<String> confirmedWarnings,
                               Long operatorId, String releaseNote) {
        ProcessDesignDefinition.Definition definition;
        try {
            definition = ProcessDesignDefinition.requirePublishable(
                    template.getDesignDefinition(), conditionCatalogFor(template));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(201, e.getMessage());
        }
        List<ProcessDesignDefinition.Node> approvals = ProcessDesignDefinition.approvalNodes(definition.nodes());
        String key = visualProcessDefinitionKey(template);
        byte[] baseZip;
        ProcessDefinitionStorage.UploadedProcessDefinition baseStored;
        try {
            baseZip = VisualBpmnGenerator.toZipBytes(key, definition);
            baseStored = processDefinitionStorage.store(key + ".zip", baseZip);
        } catch (IOException e) {
            throw new BusinessException(201, "可视化流程生成失败");
        }
        List<BpmnUserTasks.UserTaskRef> userTasks;
        try {
            userTasks = BpmnUserTasks.parse(baseZip, key);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(201, e.getMessage() + "，无法发布");
        }
        List<ProcessApproverRule> rules = visualRules(template.getId(), approvals);
        approverRuleService.validateForPublish(userTasks, rules);
        approverRuleService.validateSelfApprovalTargets(definition);
        String artifactPath = baseStored.processDefinitionPath();
        try {
            byte[] synthesized = ApproverSidecar.synthesize(
                    baseZip, key, visualSidecarRules(approvals, userTasks));
            List<ConditionNodeRules> conditionRules = ProcessDesignDefinition.conditionRules(definition);
            synthesized = ConditionSidecar.synthesize(synthesized, key, conditionRules);
            artifactPath = processDefinitionStorage
                    .store(key + ".zip", synthesized)
                    .processDefinitionPath();
        } catch (IOException e) {
            throw new BusinessException(201, "发布产物合成失败：流程 zip 无法读取");
        }
        String artifactSha256;
        try {
            artifactSha256 = processDefinitionStorage.sha256(artifactPath);
        } catch (IOException e) {
            throw new BusinessException(201, "发布产物不存在或无法读取");
        }
        ProcessDeploymentEngine.DeploymentResult deployed = deploymentEngine.deployVerified(
                artifactPath, key, artifactSha256);
        template.setProcessDefinitionKey(key);
        template.setProcessDefinitionPath(artifactPath);
        finishPublish(template, key, artifactPath, deployed, expectedRevision,
                check, confirmedWarnings, operatorId, releaseNote);
    }

    /** 当前版本模板的条件字段目录：通用表单提取 + 该模板业务映射对应的提供方字段。 */
    private List<ConditionFieldDefinition> conditionCatalogFor(ProcessTemplate template) {
        ProcessTemplateDef def = loadDef(template);
        String businessType = ApprovalTemplateSupport.resolveBusinessType(
                template, def, businessTemplateRepository.listAll());
        List<ConditionFieldDefinition> generic = ConditionFieldCatalog.fromFormProps(template.getFormProps());
        return ConditionFieldProviderRegistry.merge(
                generic, conditionFieldProviderRegistry.fieldsFor(businessType));
    }

    private void finishPublish(
            ProcessTemplate template,
            String processDefinitionKey,
            String artifactPath,
            ProcessDeploymentEngine.DeploymentResult deployed,
            int expectedRevision,
            PublishCheckVo check,
            List<String> confirmedWarnings,
            Long operatorId,
            String releaseNote) {
        ProcessTemplatePublication publication = new ProcessTemplatePublication();
        publication.setProcessTemplateId(template.getId());
        publication.setArtifactPath(artifactPath);
        publication.setArtifactSha256(deployed.sha256());
        publication.setProcessDefinitionKey(processDefinitionKey);
        publication.setDeploymentId(deployed.deploymentId());
        publication.setProcessDefinitionId(deployed.definitionId());
        publication.setPublishedBy(operatorId);
        publication.setReleaseNote(releaseNote);
        publication.setConfirmedWarnings(PublishCheckService.confirmedWarningsJson(confirmedWarnings));
        if (check != null) {
            publication.setSimulationId(check.getSimulationId());
            publication.setContentFingerprint(check.getContentFingerprint());
        }
        if (!publicationRepository.save(publication)) {
            throw new BusinessException(201, "审批模板发布记录写入失败");
        }

        ProcessTemplateDef def = loadDef(template);
        if (def == null) {
            throw new BusinessException(201, PURPOSE_REQUIRED_FOR_PUBLISH);
        }
        template.setStatus(ApprovalTemplateSupport.已发布);
        if (!templateRepository.updateVersionWithRevision(template, expectedRevision)) {
            throw new BusinessException(201, "审批模板发布状态写入失败");
        }
        if (!templateDefRepository.updateCurrentVersion(def.getId(), template.getId())) {
            throw new BusinessException(201, "审批模板当前生效版本写入失败");
        }
    }

    private static String visualProcessDefinitionKey(ProcessTemplate template) {
        return ApprovalTemplateSupport.visualProcessDefinitionKey(template.getId(), template.getVersionNo());
    }

    private static List<ProcessApproverRule> visualRules(
            Long templateId, List<ProcessDesignDefinition.Node> nodes) {
        List<ProcessApproverRule> rules = new ArrayList<>(nodes.size());
        for (ProcessDesignDefinition.Node node : nodes) {
            ProcessApproverRule rule = new ProcessApproverRule();
            rule.setProcessTemplateId(templateId);
            rule.setTaskDefinitionKey(node.id());
            rule.setSourceType(node.approver().sourceType());
            rule.setTargetId(node.approver().targetId());
            rules.add(rule);
        }
        return rules;
    }

    private static int revisionOf(ProcessTemplate template) {
        return template == null || template.getRevision() == null ? 0 : template.getRevision();
    }

    private static void validateDesignForSave(String designDefinition) {
        try {
            ProcessDesignDefinition.parseForSaveModel(designDefinition);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(201, e.getMessage());
        }
    }

    /**
     * 可视化节点的冻结 sidecar 行（#575）：来源/目标按设计定义，自审策略随节点冻结
     * （默认 DENY；旧模板/上传路径不写该字段，沿用 ADR 0069）。
     */
    private static List<ApproverSidecar.SidecarRule> visualSidecarRules(
            List<ProcessDesignDefinition.Node> approvals, List<BpmnUserTasks.UserTaskRef> userTasks) {
        List<ApproverSidecar.SidecarRule> sidecarRules = new ArrayList<>(approvals.size());
        for (ProcessDesignDefinition.Node node : approvals) {
            int order = orderOf(node.id(), userTasks);
            ProcessDesignDefinition.SelfApproval selfApproval = node.selfApproval();
            sidecarRules.add(new ApproverSidecar.SidecarRule(
                    node.id(),
                    node.approver().sourceType(),
                    node.approver().targetId(),
                    order,
                    selfApproval.mode(),
                    selfApproval.transferUser()));
        }
        return sidecarRules;
    }

    /** 规则行 → 冻结 sidecar 行；order 取该节点在 BPMN 里的步序（1 起始，失败文案用）。 */
    private static List<ApproverSidecar.SidecarRule> sidecarRules(
            List<ProcessApproverRule> rules, List<BpmnUserTasks.UserTaskRef> userTasks) {
        List<ApproverSidecar.SidecarRule> sidecarRules = new ArrayList<>(rules.size());
        for (ProcessApproverRule rule : rules) {
            sidecarRules.add(new ApproverSidecar.SidecarRule(
                    rule.getTaskDefinitionKey(), rule.getSourceType(), rule.getTargetId(),
                    orderOf(rule.getTaskDefinitionKey(), userTasks)));
        }
        return sidecarRules;
    }

    private static int orderOf(String taskDefinitionKey, List<BpmnUserTasks.UserTaskRef> userTasks) {
        for (int index = 0; index < userTasks.size(); index++) {
            if (userTasks.get(index).key().equals(taskDefinitionKey)) {
                return index + 1;
            }
        }
        return 0;
    }

    private byte[] uploadedZipBytes(String relativePath) {
        try {
            java.io.InputStream content = processDefinitionStorage.open(relativePath);
            if (content == null) {
                throw new BusinessException(201, "流程 zip 不存在或无法读取");
            }
            return content.readAllBytes();
        } catch (IOException e) {
            throw new BusinessException(201, "流程 zip 不存在或无法读取");
        } catch (IllegalArgumentException e) {
            throw new BusinessException(201, "流程 zip 路径无效");
        }
    }

    @Override
    @Transactional
    public void removeUnpublished(Long id) {
        ProcessTemplate existing = templateRepository.findByIdForUpdate(id).orElse(null);
        if (existing == null) return;
        if (!ApprovalTemplateSupport.canWrite(existing.getStatus())) {
            throw new BusinessException(201, "已发布的审批模板不能删除");
        }
        approverRuleService.removeAll(id);
        templateRepository.removeById(id);
        if (existing.getTemplateId() != null
                && templateRepository.listByTemplateId(existing.getTemplateId()).stream()
                .noneMatch(version -> !id.equals(version.getId()))) {
            templateDefRepository.removeById(existing.getTemplateId());
        }
    }

    @Override
    public List<ProcessType> findStartable() {
        // 通用「发起审批」只保留用途为通用且未被业务绑定的模板（ADR 0066/0093）：业务单据从域内
        // 发起页走 business key，不出现在这里；换绑后旧业务模板 purpose 仍为 BUSINESS。
        Set<Long> boundTemplateIds = boundTemplateIds();
        List<ProcessTemplate> published = templateRepository.listByStatus(ApprovalTemplateSupport.已发布);
        Map<Long, ProcessTemplateDef> defs = defsByTemplateId(published);
        List<ProcessTemplate> candidates = published.stream()
                .filter(template -> ApprovalTemplateSupport.canInitiate(template.getStatus()))
                .filter(template -> template.getProcessTypeId() != null)
                .collect(Collectors.toList());
        if (candidates.isEmpty()) return new ArrayList<>();
        // 一次取回本批发布记录与引擎定义，逐模板判定一次，不再重复校验。
        ListingAssessment assessment = initiableTemplateIds(candidates);
        List<ProcessTemplate> available = new ArrayList<>();
        for (ProcessTemplate template : candidates) {
            ProcessTemplateDef def = defFor(defs, template);
            boolean evidenceUsable = assessment.initiable().contains(template.getId());
            boolean bound = def != null && def.getId() != null
                    && boundTemplateIds.contains(def.getId());
            Verdict verdict = TemplateInitiationPolicy.evaluate(
                    template, def, evidenceUsable, bound, Channel.GENERIC, null);
            if (!verdict.allowed()) continue;
            attachTemplateInfo(template, def, List.of());
            template.setAvailableForInitiation(true);
            template.setAvailabilityMessage(null);
            available.add(template);
        }
        if (available.isEmpty()) return new ArrayList<>();
        Map<Long, ProcessType> types = processTypeService.findByIds(processTypeIds(available));
        Map<Long, List<ProcessTemplate>> publishedByType = available.stream()
                .collect(Collectors.groupingBy(ProcessTemplate::getProcessTypeId, LinkedHashMap::new, Collectors.toList()));
        List<ProcessType> groups = new ArrayList<>();
        for (Map.Entry<Long, List<ProcessTemplate>> entry : publishedByType.entrySet()) {
            ProcessType type = types.get(entry.getKey());
            if (type == null) continue;
            type.setProcessTemplateList(entry.getValue());
            groups.add(type);
        }
        return groups;
    }

    @Override
    public boolean canWrite(Long id) {
        ProcessTemplate template = templateRepository.getById(id);
        return template != null && ApprovalTemplateSupport.canWrite(template.getStatus());
    }

    @Override
    public UploadedProcessDefinition uploadProcessDefinition(MultipartFile file) throws IOException {
        ProcessDefinitionStorage.UploadedProcessDefinition uploaded = processDefinitionStorage.store(file);
        // 解析不出 BPMN 的 zip 允许保存（ADR 0069）：节点清单为空，发布时拒绝。
        List<BpmnUserTasks.UserTaskRef> userTasks = List.of();
        try {
            java.io.InputStream content = processDefinitionStorage.open(uploaded.processDefinitionPath());
            if (content != null) {
                userTasks = BpmnUserTasks.parse(
                        content.readAllBytes(), uploaded.processDefinitionKey());
            }
        } catch (IllegalArgumentException | IOException unparsable) {
            userTasks = List.of();
        }
        return new UploadedProcessDefinition(
                uploaded.processDefinitionPath(), uploaded.processDefinitionKey(), userTasks);
    }

    @Override
    public PublishedApproval resolveForInitiation(Long id) {
        ProcessTemplate template = templateRepository.getById(id);
        if (template == null) {
            throw new BusinessException(201, TemplateInitiationPolicy.未发布);
        }
        ProcessTemplateDef def = loadDef(template);
        attachTemplateInfo(template, def, List.of());
        ProcessTemplatePublication publication = publicationFor(id);
        PublicationVerifier.Verdict verified = null;
        boolean evidenceUsable = false;
        if (bindingComplete(publication)) {
            verified = publicationVerifier.verify(template, publication);
            evidenceUsable = verified.usable();
        }
        boolean bound = def != null && def.getId() != null
                && businessTemplateRepository.existsByProcessTemplateId(def.getId());
        Verdict verdict = TemplateInitiationPolicy.evaluate(
                template, def, evidenceUsable, bound, Channel.GENERIC, null);
        if (!verdict.allowed()) {
            throw new BusinessException(201, verdict.message());
        }
        return new PublishedApproval(template, verified.definition().id());
    }

    @Override
    public PublishedApproval resolveForBusinessInitiation(String businessType, Long templateId) {
        ProcessTemplateDef def = templateId == null ? null : templateDefRepository.getById(templateId);
        if (def == null) {
            throw new BusinessException(201, TemplateInitiationPolicy.未发布);
        }
        if (def.getCurrentVersionId() == null) {
            throw new BusinessException(201, TemplateInitiationPolicy.未发布);
        }
        ProcessTemplate version = templateRepository.getById(def.getCurrentVersionId());
        if (version == null) {
            throw new BusinessException(201, TemplateInitiationPolicy.未发布);
        }
        attachTemplateInfo(version, def, List.of());
        ProcessTemplatePublication publication = publicationFor(version.getId());
        PublicationVerifier.Verdict verified = null;
        boolean evidenceUsable = false;
        if (bindingComplete(publication)) {
            verified = publicationVerifier.verify(version, publication);
            evidenceUsable = verified.usable();
        }
        Verdict verdict = TemplateInitiationPolicy.evaluate(
                version, def, evidenceUsable, false, Channel.BUSINESS, businessType);
        if (!verdict.allowed()) {
            throw new BusinessException(201, verdict.message());
        }
        return new PublishedApproval(version, verified.definition().id());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessTemplateDetailVo updatePurpose(Long templateId, String purpose, String businessType) {
        ProcessTemplateDef def = lockDef(templateId);
        if (def == null) throw new BusinessException(201, "审批模板不存在");
        String nextPurpose = requirePurpose(purpose);
        String nextBusinessType = validateBusinessTypeForPurpose(nextPurpose, businessType);
        if (Objects.equals(def.getPurpose(), nextPurpose)
                && Objects.equals(def.getBusinessType(), nextBusinessType)) {
            return readTemplate(def.getId());
        }
        if (isPurposeLocked(def)) {
            throw new BusinessException(201, PURPOSE_LOCKED_MESSAGE);
        }
        // 只写用途与业务类型列：不覆盖并发启停写入的 enabled 或发布写入的 current_version_id。
        if (!templateDefRepository.updatePurpose(def.getId(), nextPurpose, nextBusinessType)) {
            throw new BusinessException(201, "审批模板用途写入失败");
        }
        return readTemplate(def.getId());
    }

    @Override
    public List<BusinessTemplateBindingVo> listBusinessBindings() {
        List<OaBusinessTemplate> bindings = businessTemplateRepository.listAll().stream()
                .sorted(Comparator.comparing(OaBusinessTemplate::getBusinessType,
                        Comparator.nullsLast(String::compareTo)))
                .toList();
        List<Long> templateIds = bindings.stream()
                .map(OaBusinessTemplate::getProcessTemplateId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, ProcessTemplateDef> defs = templateIds.isEmpty() ? Map.of()
                : templateDefRepository.listByIds(templateIds).stream()
                .collect(Collectors.toMap(ProcessTemplateDef::getId, Function.identity(),
                        (first, second) -> first));
        List<BusinessTemplateBindingVo> result = new ArrayList<>(bindings.size());
        for (OaBusinessTemplate binding : bindings) {
            ProcessTemplateDef def = binding.getProcessTemplateId() == null
                    ? null : defs.get(binding.getProcessTemplateId());
            result.add(toBindingVo(binding.getBusinessType(), binding.getProcessTemplateId(), def));
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BusinessTemplateBindingVo bindBusinessTemplate(String businessType, Long templateId) {
        String normalizedBusinessType = trimToNull(businessType);
        if (normalizedBusinessType == null) {
            throw new BusinessException(201, "业务类型不能为空");
        }
        if (callbackRegistry.get(normalizedBusinessType) == null) {
            throw new BusinessException(201, "业务类型无效");
        }
        if (templateId == null) {
            throw new BusinessException(201, "审批模板标识不能为空");
        }
        // 事务内首条 DB 查询：锁定该业务类型当前绑定行，随后校验目标模板。
        businessTemplateRepository.findByBusinessTypeForUpdate(normalizedBusinessType);
        ProcessTemplateDef def = templateDefRepository.getById(templateId);
        if (def == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        if (!ApprovalTemplateSupport.isBusinessPurpose(def.getPurpose())) {
            throw new BusinessException(201, "只能绑定业务单据用途的审批模板");
        }
        if (!normalizedBusinessType.equals(def.getBusinessType())) {
            throw new BusinessException(201, "业务类型与模板用途不匹配");
        }
        if (def.getCurrentVersionId() == null) {
            throw new BusinessException(201, "业务模板尚未发布生效，不能绑定");
        }
        if (!ApprovalTemplateSupport.isEnabled(def.getEnabled())) {
            throw new BusinessException(201, "业务模板已停用，不能绑定");
        }
        boolean boundElsewhere = businessTemplateRepository.listAll().stream()
                .anyMatch(binding -> templateId.equals(binding.getProcessTemplateId())
                        && !normalizedBusinessType.equals(binding.getBusinessType()));
        if (boundElsewhere) {
            throw new BusinessException(201, "该审批模板已绑定其他业务类型");
        }
        businessTemplateRepository.bind(normalizedBusinessType, templateId);
        return toBindingVo(normalizedBusinessType, templateId, def);
    }

    @Override
    public List<String> listBusinessTypes() {
        return callbackRegistry.businessTypes();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessTemplateDetailVo setEnabled(Long templateId, boolean enabled) {
        ProcessTemplateDef def = resolveDef(templateId);
        if (def == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        boolean currentlyEnabled = ApprovalTemplateSupport.isEnabled(def.getEnabled());
        if (enabled && !currentlyEnabled) {
            requireActivationEligible(def);
        }
        // 只写启停列：避免用读到的旧快照覆盖并发发布写入的 current_version_id。
        if (!templateDefRepository.updateEnabled(def.getId(), enabled)) {
            throw new BusinessException(201, "审批模板启停状态写入失败");
        }
        return readTemplate(def.getId());
    }

    /**
     * 重新启用门槛（ADR 0093）：当前生效版本必须已发布且发布证据可用，用途、入口与业务绑定
     * 均通过 {@link TemplateInitiationPolicy} 同一判定；未发布模板没有可核验的证据。
     */
    private void requireActivationEligible(ProcessTemplateDef def) {
        if (def.getCurrentVersionId() == null) {
            throw new BusinessException(201, "模板尚未发布生效，不能启用");
        }
        ProcessTemplate version = templateRepository.getById(def.getCurrentVersionId());
        if (version == null || !ApprovalTemplateSupport.canInitiate(version.getStatus())) {
            throw new BusinessException(201, "模板尚未发布生效，不能启用");
        }
        ProcessTemplatePublication publication = publicationFor(version.getId());
        boolean evidenceUsable = bindingComplete(publication)
                && publicationVerifier.verify(version, publication).usable();
        List<OaBusinessTemplate> bindings = businessTemplateRepository.listAll();
        boolean bound = bindings.stream()
                .anyMatch(binding -> def.getId().equals(binding.getProcessTemplateId()));
        Verdict verdict;
        if (ApprovalTemplateSupport.isBusinessPurpose(def.getPurpose())) {
            String businessType = def.getBusinessType();
            if (!StringUtils.hasText(businessType) || callbackRegistry.get(businessType) == null) {
                throw new BusinessException(201, "业务类型无效");
            }
            boolean bindingMismatch = bindings.stream()
                    .anyMatch(binding -> def.getId().equals(binding.getProcessTemplateId())
                            && !Objects.equals(binding.getBusinessType(), businessType));
            if (bindingMismatch) {
                throw new BusinessException(201, TemplateInitiationPolicy.业务模板与业务类型不符);
            }
            verdict = TemplateInitiationPolicy.evaluateForActivation(
                    version, def, evidenceUsable, bound, Channel.BUSINESS, businessType);
        } else {
            verdict = TemplateInitiationPolicy.evaluateForActivation(
                    version, def, evidenceUsable, bound, Channel.GENERIC, null);
        }
        if (!verdict.allowed()) {
            throw new BusinessException(201, verdict.message());
        }
    }

    @Override
    public List<ConditionFieldDefinition> listConditionFields(String businessType) {
        if (!StringUtils.hasText(businessType)) {
            return List.of();
        }
        return conditionFieldProviderRegistry.fieldsFor(businessType.trim());
    }

    @Override
    public ProcessTemplate resolveCurrentVersion(Long versionId) {
        if (versionId == null) {
            return null;
        }
        ProcessTemplate requested = templateRepository.getById(versionId);
        if (requested == null) {
            return null;
        }
        Long templateId = requested.getTemplateId() != null
                ? requested.getTemplateId() : requested.getId();
        ProcessTemplateDef def = templateDefRepository.getById(templateId);
        if (def == null || def.getCurrentVersionId() == null) {
            return null;
        }
        Long currentVersionId = def.getCurrentVersionId();
        if (currentVersionId.equals(requested.getId())) {
            return readForInitiation(versionId);
        }
        return readForInitiation(currentVersionId);
    }

    /**
     * 切库恢复（ADR 0003）：编排完全由发布判定 verdict 驱动——证据问题停止；
     * 绑定不一致停止；可用且部署绑定空则按记录 definitionId 查得的引擎定义回填
     * （可靠依据非猜测）；定义缺失经 port 重部署。停止文案逐字，批量全部成功才生效。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int restorePublished() {
        List<ProcessTemplate> templates = templateRepository.listPublishedForUpdate();
        int restored = 0;
        for (ProcessTemplate template : templates) {
            ProcessTemplatePublication publication = publicationFor(template.getId());
            PublicationVerifier.Verdict verdict = publicationVerifier.verify(template, publication);
            if (verdict.evidenceProblem() != null) {
                throw new BusinessException(201, "切库恢复停止：审批模板 " + template.getId()
                        + " " + TemplateInitiationPolicy.证据不可用 + "（" + verdict.evidenceProblem() + "）");
            }
            if (verdict.binding() instanceof PublicationVerifier.Binding.Inconsistent) {
                throw new BusinessException(201, "切库恢复停止：审批模板发布绑定与流程定义不一致");
            }
            if (verdict.binding() instanceof PublicationVerifier.Binding.Usable usable) {
                if (!StringUtils.hasText(publication.getDeploymentId())) {
                    publication.setDeploymentId(usable.definition().deploymentId());
                    if (!publicationRepository.updateById(publication)) {
                        throw new BusinessException(201, "切库恢复停止：审批模板发布绑定写入失败");
                    }
                    restored++;
                }
                continue;
            }
            // Binding.DefinitionMissing：定义缺失，按发布记录经 port 重部署重取绑定。
            ProcessDeploymentEngine.DeploymentResult deployed = deploymentEngine.deployVerified(
                    publication.getArtifactPath(),
                    publication.getProcessDefinitionKey(),
                    publication.getArtifactSha256());
            publication.setDeploymentId(deployed.deploymentId());
            publication.setProcessDefinitionId(deployed.definitionId());
            if (!publicationRepository.updateById(publication)) {
                throw new BusinessException(201, "切库恢复停止：审批模板发布绑定写入失败");
            }
            restored++;
        }
        return restored;
    }

    /** 列表读侧的批量可用性标注：可发起的模板统一一次取回发布记录与引擎定义。 */
    private void applyListingAvailability(
            List<ProcessTemplate> templates,
            Map<Long, ProcessTemplateDef> defs,
            Set<Long> boundTemplateIds) {
        List<ProcessTemplate> candidates = templates.stream()
                .filter(template -> ApprovalTemplateSupport.canInitiate(template.getStatus()))
                .collect(Collectors.toList());
        ListingAssessment assessment = initiableTemplateIds(candidates);
        for (ProcessTemplate template : templates) {
            boolean canInitiate = ApprovalTemplateSupport.canInitiate(template.getStatus());
            if (!canInitiate) {
                template.setAvailableForInitiation(false);
                template.setAvailabilityMessage(null);
                continue;
            }
            ProcessTemplateDef def = defFor(defs, template);
            boolean evidenceUsable = assessment.initiable().contains(template.getId());
            boolean bound = def != null && def.getId() != null
                    && boundTemplateIds.contains(def.getId());
            Verdict verdict = TemplateInitiationPolicy.evaluate(
                    template, def, evidenceUsable, bound, Channel.GENERIC, null);
            template.setAvailableForInitiation(verdict.allowed());
            template.setAvailabilityMessage(verdict.allowed() ? null : verdict.message());
        }
    }

    /**
     * 列表/可发起清单的批量可发起判定：#464 只做轻量证据判定（不逐模板读 zip/算摘要），
     * 但发布记录完整性门槛与 {@link #resolveForInitiation} 一致——deploymentId 非空才算可发起
     * （#461 review，ADR 0003/0046；缺失绑定只在切库恢复回填后可用）。
     */
    private ListingAssessment initiableTemplateIds(List<ProcessTemplate> templates) {
        if (templates.isEmpty()) {
            return new ListingAssessment(Set.of(), Map.of(), Map.of());
        }
        List<Long> ids = templates.stream()
                .map(ProcessTemplate::getId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        Map<Long, ProcessTemplatePublication> publicationsByTemplateId = publicationRepository
                .listByTemplateIds(ids).stream()
                .collect(Collectors.toMap(ProcessTemplatePublication::getProcessTemplateId,
                        Function.identity(), (first, second) -> first));
        Map<Long, PublicationVerifier.Verdict> verdicts =
                publicationVerifier.verifyForListing(templates, publicationsByTemplateId);
        Set<Long> initiable = new LinkedHashSet<>();
        for (ProcessTemplate template : templates) {
            PublicationVerifier.Verdict verdict = verdicts.get(template.getId());
            if (verdict != null && verdict.usable()
                    && bindingComplete(publicationsByTemplateId.get(template.getId()))) {
                initiable.add(template.getId());
            }
        }
        return new ListingAssessment(initiable, publicationsByTemplateId, verdicts);
    }

    private static List<Long> processTypeIds(List<ProcessTemplate> templates) {
        return templates.stream()
                .map(ProcessTemplate::getProcessTypeId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
    }

    private boolean evidenceUsable(ProcessTemplate template) {
        ProcessTemplatePublication publication = publicationFor(template.getId());
        return bindingComplete(publication)
                && publicationVerifier.verify(template, publication).usable();
    }

    /**
     * 发布记录完整性守卫：已记录的部署绑定仍需完整——发布即写入 deploymentId，
     * 缺失说明记录不完整，恢复补齐前不可发起；verdict 对此判「可用」是给切库恢复
     * 回填用的，不是给发起用的。
     */
    private boolean bindingComplete(ProcessTemplatePublication publication) {
        return publication != null && StringUtils.hasText(publication.getDeploymentId());
    }

    private void addAvailability(ProcessTemplate template, ProcessTemplateDef def) {
        if (!ApprovalTemplateSupport.canInitiate(template.getStatus())) {
            template.setAvailableForInitiation(false);
            template.setAvailabilityMessage(null);
            return;
        }
        boolean bound = def != null && def.getId() != null
                && businessTemplateRepository.existsByProcessTemplateId(def.getId());
        Verdict verdict = TemplateInitiationPolicy.evaluate(
                template, def, evidenceUsable(template), bound, Channel.GENERIC, null);
        template.setAvailableForInitiation(verdict.allowed());
        template.setAvailabilityMessage(verdict.allowed() ? null : verdict.message());
    }

    private void enrichVersionAvailability(ProcessTemplate version, ProcessTemplateDef def, boolean bound) {
        if (!ApprovalTemplateSupport.canInitiate(version.getStatus())) {
            version.setAvailableForInitiation(false);
            version.setAvailabilityMessage(null);
            return;
        }
        Verdict verdict = TemplateInitiationPolicy.evaluate(
                version, def, evidenceUsable(version), bound, Channel.GENERIC, null);
        version.setAvailableForInitiation(verdict.allowed());
        version.setAvailabilityMessage(verdict.allowed() ? null : verdict.message());
    }

    private ProcessTemplatePublication publicationFor(Long templateId) {
        return publicationRepository.findByTemplateId(templateId).orElse(null);
    }

    private static ProcessTemplateDef defFor(
            Map<Long, ProcessTemplateDef> defs, ProcessTemplate template) {
        if (defs == null || template == null || template.getTemplateId() == null) return null;
        return defs.get(template.getTemplateId());
    }

    private ProcessTemplateDef loadDef(ProcessTemplate template) {
        if (template == null || template.getTemplateId() == null) return null;
        return templateDefRepository.getById(template.getTemplateId());
    }

    private ProcessTemplateDef resolveDef(Long templateId) {
        if (templateId == null) return null;
        ProcessTemplateDef def = templateDefRepository.getById(templateId);
        if (def != null) return def;
        ProcessTemplate version = templateRepository.getById(templateId);
        if (version != null && version.getTemplateId() != null) {
            return templateDefRepository.getById(version.getTemplateId());
        }
        return null;
    }

    /** 用途变更事务的模板层行锁读（正常路径第一条 DB 查询即锁读，兼容按版本 id 传参的旧调用）。 */
    private ProcessTemplateDef lockDef(Long templateId) {
        if (templateId == null) return null;
        ProcessTemplateDef def = templateDefRepository.findByIdForUpdate(templateId).orElse(null);
        if (def != null) return def;
        ProcessTemplate version = templateRepository.getById(templateId);
        if (version != null && version.getTemplateId() != null) {
            return templateDefRepository.findByIdForUpdate(version.getTemplateId()).orElse(null);
        }
        return null;
    }

    private Map<Long, ProcessTemplateDef> defsByTemplateId(List<ProcessTemplate> templates) {
        List<Long> templateIds = templates.stream()
                .map(ProcessTemplate::getTemplateId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (templateIds.isEmpty()) return Map.of();
        return templateDefRepository.listByIds(templateIds).stream()
                .collect(Collectors.toMap(ProcessTemplateDef::getId, Function.identity(),
                        (first, second) -> first));
    }

    private Set<Long> boundTemplateIds() {
        return businessTemplateRepository.listAll().stream()
                .map(OaBusinessTemplate::getProcessTemplateId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private Map<Long, List<ProcessTemplate>> versionsByTemplateId(List<ProcessTemplate> templates) {
        Collection<Long> templateIds = templates.stream()
                .map(ProcessTemplate::getTemplateId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (templateIds.isEmpty()) return Map.of();
        return templateRepository.listByTemplateIds(templateIds).stream()
                .collect(Collectors.groupingBy(ProcessTemplate::getTemplateId));
    }

    private void attachTemplateInfo(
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
        template.setPurposeLocked(isPurposeLocked(def));
        template.setVersions(versions);
    }

    private List<ProcessTemplate> summarize(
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
            summary.setApproverRules(version.getId() == null
                    ? List.of() : rules.getOrDefault(version.getId(), List.of()));
            summary.setCreateTime(version.getCreateTime());
            summary.setUpdateTime(version.getUpdateTime());
            attachTemplateInfo(summary, def, List.of());
            summaries.add(summary);
        }
        return summaries;
    }

    /** 版本清单的审批人规则批量读：一次取回全部规则行，按版本 id 分组（避免逐版本查询）。 */
    private Map<Long, List<ProcessApproverRule>> rulesByVersion(Collection<ProcessTemplate> versions) {
        if (versions == null || versions.isEmpty()) return Map.of();
        List<Long> ids = versions.stream()
                .map(ProcessTemplate::getId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (ids.isEmpty()) return Map.of();
        Map<Long, List<ProcessApproverRule>> rules = approverRuleService.findRulesByTemplateIds(ids);
        return rules == null ? Map.of() : rules;
    }

    /**
     * 取已存在的模板层；旧形状（手工 SQL 造数等缺少模板层的行）或缺失时按当前版本补齐，
     * 用途记为待核实（不默认改成通用，需管理员确认后进入通用发起）。
     */
    private ProcessTemplateDef ensureTemplateDef(ProcessTemplate version) {
        if (version.getTemplateId() != null) {
            ProcessTemplateDef existing = templateDefRepository.getById(version.getTemplateId());
            if (existing != null) return existing;
        }
        ProcessTemplateDef def = new ProcessTemplateDef();
        def.setName(version.getName());
        def.setIconUrl(version.getIconUrl());
        def.setProcessTypeId(version.getProcessTypeId());
        def.setDescription(version.getDescription());
        def.setPurpose(ApprovalTemplateSupport.用途_待核实);
        def.setBusinessType(null);
        def.setEnabled(1);
        templateDefRepository.save(def);
        version.setTemplateId(def.getId());
        if (version.getVersionNo() == null) version.setVersionNo(1);
        if (version.getProcessSource() == null) {
            version.setProcessSource(ApprovalTemplateSupport.来源_上传);
        }
        return def;
    }

    private void syncTemplateDef(
            ProcessTemplateDef def, ProcessTemplate existing, ProcessTemplate updated) {
        if (def == null) return;
        String name = updated.getName() != null ? updated.getName() : existing.getName();
        String iconUrl = updated.getIconUrl() != null ? updated.getIconUrl() : existing.getIconUrl();
        Long processTypeId = updated.getProcessTypeId() != null
                ? updated.getProcessTypeId() : existing.getProcessTypeId();
        String description = updated.getDescription() != null
                ? updated.getDescription() : existing.getDescription();
        // 只写元数据列：不覆盖并发启停的 enabled 或发布写入的 current_version_id。
        templateDefRepository.updateMetadata(def.getId(), name, iconUrl, processTypeId, description);
    }

    private boolean applyRequestedPurpose(ProcessTemplateDef def, ProcessTemplate updated) {
        String rawPurpose = trimToNull(updated.getTemplatePurpose());
        String rawBusinessType = trimToNull(updated.getTemplateBusinessType());
        if (rawPurpose == null || ApprovalTemplateSupport.isUnknownPurpose(rawPurpose)) {
            if (rawBusinessType != null) {
                throw new BusinessException(201, "选择业务类型前请先选择模板用途");
            }
            return false;
        }
        String purpose = requirePurpose(rawPurpose);
        String businessType = validateBusinessTypeForPurpose(purpose, updated.getTemplateBusinessType());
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

    private static boolean isPurposeLocked(ProcessTemplateDef def) {
        return def != null
                && !ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose())
                && def.getCurrentVersionId() != null;
    }

    private static String requirePurpose(String raw) {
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

    private String validateBusinessTypeForPurpose(String purpose, String rawBusinessType) {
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

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static BusinessTemplateBindingVo toBindingVo(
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

    private record ListingAssessment(
            Set<Long> initiable,
            Map<Long, ProcessTemplatePublication> publications,
            Map<Long, PublicationVerifier.Verdict> verdicts) {
    }
}
