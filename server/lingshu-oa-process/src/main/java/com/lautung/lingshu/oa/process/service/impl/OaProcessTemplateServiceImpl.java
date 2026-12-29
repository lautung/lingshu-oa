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
import com.lautung.lingshu.oa.process.repository.OaBusinessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateDefRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplatePublicationRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.service.OaProcessApproverRuleService;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.process.service.OaProcessTypeService;
import com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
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

    private static final String PUBLISHED_UNAVAILABLE = "暂不可发起，需核实原审批内容";
    private static final String PUBLISHED_PURPOSE_REVIEW = "暂不可发起，需核实模板用途或关系";
    private static final String PUBLISHED_DISABLED = "审批模板已停用，暂不可发起";
    private static final String PUBLISHED_BUSINESS = "业务单据请从业务页发起";
    private static final String PUBLISHED_NOT_CURRENT = "非当前生效版本，不可发起";
    private static final String PURPOSE_REVIEW_MESSAGE = "模板用途或版本关系无法确认，请核实";

    private final OaProcessTemplateRepository templateRepository;
    private final OaProcessTypeService processTypeService;
    private final OaProcessTemplatePublicationRepository publicationRepository;
    private final ProcessDefinitionStorage processDefinitionStorage;
    private final ProcessDeploymentEngine deploymentEngine;
    private final PublicationVerifier publicationVerifier;
    private final OaProcessApproverRuleService approverRuleService;
    private final OaBusinessTemplateRepository businessTemplateRepository;
    private final OaProcessTemplateDefRepository templateDefRepository;
    private final ConditionFieldProviderRegistry conditionFieldProviderRegistry;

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
            ConditionFieldProviderRegistry conditionFieldProviderRegistry) {
        this.templateRepository = templateRepository;
        this.processTypeService = processTypeService;
        this.publicationRepository = publicationRepository;
        this.processDefinitionStorage = processDefinitionStorage;
        this.deploymentEngine = deploymentEngine;
        this.publicationVerifier = publicationVerifier;
        this.approverRuleService = approverRuleService;
        this.businessTemplateRepository = businessTemplateRepository;
        this.templateDefRepository = templateDefRepository;
        this.conditionFieldProviderRegistry = conditionFieldProviderRegistry;
    }

    @Override
    public IPage<ProcessTemplate> findPage(Page<ProcessTemplate> pageParam) {
        IPage<ProcessTemplate> page = templateRepository.pageAll(pageParam);
        List<ProcessTemplate> records = page.getRecords();
        if (!records.isEmpty()) {
            Map<Long, ProcessType> types = processTypeService.findByIds(processTypeIds(records));
            Map<Long, ProcessTemplateDef> defs = defsByTemplateId(records);
            Map<Long, List<ProcessTemplate>> versionsByTemplate = versionsByTemplateId(records);
            for (ProcessTemplate template : records) {
                ProcessType type = template.getProcessTypeId() == null
                        ? null : types.get(template.getProcessTypeId());
                if (type != null) template.setProcessTypeName(type.getName());
                ProcessTemplateDef def = defFor(defs, template);
                List<ProcessTemplate> versions = template.getTemplateId() == null
                        ? List.of() : versionsByTemplate.getOrDefault(template.getTemplateId(), List.of());
                attachTemplateInfo(template, def, summarize(versions, def));
            }
            applyListingAvailability(records, defs);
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
        attachTemplateInfo(template, def, summarize(versions, def));
        if (template.getProcessTypeId() != null) {
            ProcessType type = processTypeService.findById(template.getProcessTypeId());
            if (type != null) template.setProcessTypeName(type.getName());
        }
        addAvailability(template, def);
        return template;
    }

    @Override
    public ProcessTemplateDetailVo readTemplate(Long templateId) {
        ProcessTemplateDef def = templateDefRepository.getById(templateId);
        if (def == null) {
            ProcessTemplate version = templateRepository.getById(templateId);
            if (version != null && version.getTemplateId() != null) {
                def = templateDefRepository.getById(version.getTemplateId());
            }
        }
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
        List<ProcessTemplate> versions = templateRepository.listByTemplateId(def.getId());
        List<ProcessTemplate> summaries = summarize(versions, def);
        for (ProcessTemplate version : summaries) {
            enrichRestrictedAvailability(version, def);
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
        boolean templateUsable = def != null
                && ApprovalTemplateSupport.isEnabled(def.getEnabled())
                && !ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose());
        boolean available = evidenceUsable && templateUsable;
        template.setAvailableForInitiation(available);
        if (!available) {
            if (!evidenceUsable) {
                template.setAvailabilityMessage(PUBLISHED_UNAVAILABLE);
            } else if (def == null || ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose())) {
                template.setAvailabilityMessage(PUBLISHED_PURPOSE_REVIEW);
            } else {
                template.setAvailabilityMessage(PUBLISHED_DISABLED);
            }
        } else {
            template.setAvailabilityMessage(null);
        }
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
            ProcessTemplateDef def = ensureTemplateDef(existing);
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
            if (!templateRepository.updateById(template)) {
                throw new BusinessException(201, "审批模板不存在");
            }
            syncTemplateDef(def, existing, template);
            return;
        }
        String source = template.getProcessSource();
        if (source == null) source = ApprovalTemplateSupport.来源_上传;
        if (!ApprovalTemplateSupport.isKnownProcessSource(source)) {
            throw new BusinessException(201, "流程来源无效");
        }
        if (ApprovalTemplateSupport.来源_可视化.equals(source)) {
            validateDesignForSave(template.getDesignDefinition());
        } else {
            template.setDesignDefinition(null);
        }
        template.setStatus(ApprovalTemplateSupport.未发布);
        template.setProcessSource(source);
        ProcessTemplateDef def = new ProcessTemplateDef();
        def.setName(template.getName());
        def.setIconUrl(template.getIconUrl());
        def.setProcessTypeId(template.getProcessTypeId());
        def.setDescription(template.getDescription());
        def.setPurpose(ApprovalTemplateSupport.用途_通用);
        def.setEnabled(1);
        templateDefRepository.save(def);
        template.setTemplateId(def.getId());
        template.setVersionNo(1);
        templateRepository.save(template);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publish(Long id) {
        ProcessTemplate template = templateRepository.findByIdForUpdate(id).orElse(null);
        if (template == null) throw new BusinessException(201, "审批模板不存在");
        if (!ApprovalTemplateSupport.canWrite(template.getStatus())) {
            throw new BusinessException(201, "已发布的审批模板不能再发布");
        }
        if (ApprovalTemplateSupport.来源_可视化.equals(template.getProcessSource())) {
            publishVisual(template);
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
        finishPublish(template, template.getProcessDefinitionKey(), artifactPath, deployed);
    }

    private void publishVisual(ProcessTemplate template) {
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
        String artifactPath = baseStored.processDefinitionPath();
        try {
            byte[] synthesized = ApproverSidecar.synthesize(
                    baseZip, key, sidecarRules(rules, userTasks));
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
        finishPublish(template, key, artifactPath, deployed);
    }

    /** 当前版本模板的条件字段目录：通用表单提取 + 该模板业务映射对应的提供方字段。 */
    private List<ConditionFieldDefinition> conditionCatalogFor(ProcessTemplate template) {
        String businessType = null;
        if (template.getId() != null) {
            businessType = businessTemplateRepository.listAll().stream()
                    .filter(mapping -> template.getId().equals(mapping.getProcessTemplateId()))
                    .map(OaBusinessTemplate::getBusinessType)
                    .filter(StringUtils::hasText)
                    .findFirst()
                    .orElse(null);
        }
        List<ConditionFieldDefinition> generic = ConditionFieldCatalog.fromFormProps(template.getFormProps());
        return ConditionFieldProviderRegistry.merge(
                generic, conditionFieldProviderRegistry.fieldsFor(businessType));
    }

    private void finishPublish(
            ProcessTemplate template,
            String processDefinitionKey,
            String artifactPath,
            ProcessDeploymentEngine.DeploymentResult deployed) {
        ProcessTemplatePublication publication = new ProcessTemplatePublication();
        publication.setProcessTemplateId(template.getId());
        publication.setArtifactPath(artifactPath);
        publication.setArtifactSha256(deployed.sha256());
        publication.setProcessDefinitionKey(processDefinitionKey);
        publication.setDeploymentId(deployed.deploymentId());
        publication.setProcessDefinitionId(deployed.definitionId());
        publicationRepository.save(publication);

        ProcessTemplateDef def = ensureTemplateDef(template);
        template.setStatus(ApprovalTemplateSupport.已发布);
        if (!templateRepository.updateById(template)) {
            throw new BusinessException(201, "审批模板发布状态写入失败");
        }
        def.setCurrentVersionId(template.getId());
        if (!templateDefRepository.updateById(def)) {
            throw new BusinessException(201, "审批模板当前生效版本写入失败");
        }
    }

    private static String visualProcessDefinitionKey(ProcessTemplate template) {
        int versionNo = template.getVersionNo() == null ? 1 : template.getVersionNo();
        return "visual_" + template.getId() + "_v" + versionNo;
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

    private static void validateDesignForSave(String designDefinition) {
        try {
            ProcessDesignDefinition.parseForSaveModel(designDefinition);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(201, e.getMessage());
        }
    }

    /** 规则行 → 冻结 sidecar 行；order 取该节点在 BPMN 里的步序（1 起始，失败文案用）。 */
    private static List<ApproverSidecar.SidecarRule> sidecarRules(
            List<ProcessApproverRule> rules, List<BpmnUserTasks.UserTaskRef> userTasks) {
        List<ApproverSidecar.SidecarRule> sidecarRules = new ArrayList<>(rules.size());
        for (ProcessApproverRule rule : rules) {
            int order = 0;
            for (int index = 0; index < userTasks.size(); index++) {
                if (userTasks.get(index).key().equals(rule.getTaskDefinitionKey())) {
                    order = index + 1;
                    break;
                }
            }
            sidecarRules.add(new ApproverSidecar.SidecarRule(
                    rule.getTaskDefinitionKey(), rule.getSourceType(), rule.getTargetId(), order));
        }
        return sidecarRules;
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
        // 通用「发起审批」只保留无专用单据的模板（ADR 0066）：业务单据从域内发起页走
        // business key，不出现在这里。映射表是小表，一次取回模板 id 集合。
        Set<Long> businessTemplateIds = businessTemplateRepository.listAll().stream()
                .map(OaBusinessTemplate::getProcessTemplateId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        List<ProcessTemplate> published = templateRepository.listByStatus(ApprovalTemplateSupport.已发布);
        Map<Long, ProcessTemplateDef> defs = defsByTemplateId(published);
        List<ProcessTemplate> candidates = published.stream()
                .filter(template -> ApprovalTemplateSupport.canInitiate(template.getStatus()))
                .filter(template -> !businessTemplateIds.contains(template.getId()))
                .filter(template -> template.getProcessTypeId() != null)
                .filter(template -> genericEligible(template, defFor(defs, template)))
                .collect(Collectors.toList());
        if (candidates.isEmpty()) return new ArrayList<>();
        // 一次取回本批发布记录与引擎定义，逐模板判定一次，不再重复校验。
        Set<Long> initiableIds = initiableTemplateIds(candidates).initiable();
        List<ProcessTemplate> available = new ArrayList<>();
        for (ProcessTemplate template : candidates) {
            if (!initiableIds.contains(template.getId())) continue;
            ProcessTemplateDef def = defFor(defs, template);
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
        if (template == null || !ApprovalTemplateSupport.canInitiate(template.getStatus())) {
            throw new BusinessException(201, "未发布的审批模板不能发起");
        }
        ProcessTemplateDef def = loadDef(template);
        attachTemplateInfo(template, def, List.of());
        ProcessTemplatePublication publication = publicationFor(id);
        if (!bindingComplete(publication)) {
            throw new BusinessException(201, PUBLISHED_UNAVAILABLE);
        }
        PublicationVerifier.Verdict verdict = publicationVerifier.verify(template, publication);
        if (!verdict.usable()) {
            throw new BusinessException(201, PUBLISHED_UNAVAILABLE);
        }
        return new PublishedApproval(template, verdict.definition().id());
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
                        + " " + PUBLISHED_UNAVAILABLE + "（" + verdict.evidenceProblem() + "）");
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
            List<ProcessTemplate> templates, Map<Long, ProcessTemplateDef> defs) {
        List<ProcessTemplate> candidates = templates.stream()
                .filter(template -> ApprovalTemplateSupport.canInitiate(template.getStatus()))
                .collect(Collectors.toList());
        ListingAssessment assessment = initiableTemplateIds(candidates);
        for (ProcessTemplate template : templates) {
            ProcessTemplateDef def = defFor(defs, template);
            boolean canInitiate = ApprovalTemplateSupport.canInitiate(template.getStatus());
            boolean available = canInitiate && assessment.initiable().contains(template.getId())
                    && genericEligible(template, def);
            template.setAvailableForInitiation(available);
            template.setAvailabilityMessage(
                    !available && canInitiate
                            ? unavailableMessage(template, def, assessment)
                            : null);
        }
    }

    private String unavailableMessage(
            ProcessTemplate template,
            ProcessTemplateDef def,
            ListingAssessment assessment) {
        ProcessTemplatePublication publication =
                assessment.publications().get(template.getId());
        PublicationVerifier.Verdict verdict = assessment.verdicts().get(template.getId());
        if (!bindingComplete(publication) || verdict == null || !verdict.usable()) {
            return PUBLISHED_UNAVAILABLE;
        }
        if (def == null || ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose())) {
            return PUBLISHED_PURPOSE_REVIEW;
        }
        if (!ApprovalTemplateSupport.isEnabled(def.getEnabled())) {
            return PUBLISHED_DISABLED;
        }
        if (!ApprovalTemplateSupport.isGenericPurpose(def.getPurpose())) {
            return PUBLISHED_BUSINESS;
        }
        if (!Objects.equals(def.getCurrentVersionId(), template.getId())) {
            return PUBLISHED_NOT_CURRENT;
        }
        return PUBLISHED_UNAVAILABLE;
    }

    private boolean genericEligible(ProcessTemplate template, ProcessTemplateDef def) {
        if (def == null) return false;
        if (!ApprovalTemplateSupport.isEnabled(def.getEnabled())) return false;
        if (!ApprovalTemplateSupport.isGenericPurpose(def.getPurpose())) return false;
        return Objects.equals(def.getCurrentVersionId(), template.getId());
    }

    /**
     * 列表/可发起清单的批量可发起判定：#464 只做轻量证据判定（不逐模板读 zip/算摘要），
     * 但发布记录完整性门槛与 {@link #startable} 一致——deploymentId 非空才算可发起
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

    /**
     * 读侧归并（ADR 0003）：证据问题与绑定问题由 verdict 区分，对外同一条
     * 「暂不可发起，需核实原审批内容」；记录完整性先经 {@link #bindingComplete} 把关。
     */
    private boolean startable(ProcessTemplate template, ProcessTemplateDef def) {
        if (!ApprovalTemplateSupport.canInitiate(template.getStatus())) return false;
        if (!genericEligible(template, def)) return false;
        ProcessTemplatePublication publication = publicationFor(template.getId());
        return bindingComplete(publication)
                && publicationVerifier.verify(template, publication).usable();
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
        boolean available = startable(template, def);
        template.setAvailableForInitiation(available);
        if (!available && ApprovalTemplateSupport.canInitiate(template.getStatus())) {
            if (!evidenceUsable(template)) {
                template.setAvailabilityMessage(PUBLISHED_UNAVAILABLE);
            } else if (def == null || ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose())) {
                template.setAvailabilityMessage(PUBLISHED_PURPOSE_REVIEW);
            } else if (!ApprovalTemplateSupport.isEnabled(def.getEnabled())) {
                template.setAvailabilityMessage(PUBLISHED_DISABLED);
            } else if (!ApprovalTemplateSupport.isGenericPurpose(def.getPurpose())) {
                template.setAvailabilityMessage(PUBLISHED_BUSINESS);
            } else if (!Objects.equals(def.getCurrentVersionId(), template.getId())) {
                template.setAvailabilityMessage(PUBLISHED_NOT_CURRENT);
            } else {
                template.setAvailabilityMessage(PUBLISHED_UNAVAILABLE);
            }
        } else {
            template.setAvailabilityMessage(null);
        }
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
        template.setVersions(versions);
    }

    private List<ProcessTemplate> summarize(
            List<ProcessTemplate> versions, ProcessTemplateDef def) {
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
            summary.setStatus(version.getStatus());
            summary.setProcessDefinitionKey(version.getProcessDefinitionKey());
            summary.setProcessDefinitionPath(version.getProcessDefinitionPath());
            summary.setCreateTime(version.getCreateTime());
            summary.setUpdateTime(version.getUpdateTime());
            attachTemplateInfo(summary, def, List.of());
            summaries.add(summary);
        }
        return summaries;
    }

    private void enrichRestrictedAvailability(ProcessTemplate version, ProcessTemplateDef def) {
        if (!ApprovalTemplateSupport.canInitiate(version.getStatus())) {
            version.setAvailableForInitiation(false);
            version.setAvailabilityMessage(null);
            return;
        }
        version.setAvailableForInitiation(false);
        version.setAvailabilityMessage(def == null || ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose())
                ? PUBLISHED_PURPOSE_REVIEW : PUBLISHED_UNAVAILABLE);
    }

    /**
     * 取已存在的模板层；旧形状（手工 SQL 造数等缺少模板层的行）或缺失时按当前版本补齐，
     * 用途默认通用审批（由正常业务路径创建/编辑的模板）。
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
        String purpose = version.getTemplatePurpose() == null
                ? ApprovalTemplateSupport.用途_通用 : version.getTemplatePurpose();
        def.setPurpose(ApprovalTemplateSupport.isUnknownPurpose(purpose)
                ? ApprovalTemplateSupport.用途_通用 : purpose);
        def.setBusinessType(version.getTemplateBusinessType());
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
        def.setName(updated.getName() != null ? updated.getName() : existing.getName());
        def.setIconUrl(updated.getIconUrl() != null ? updated.getIconUrl() : existing.getIconUrl());
        def.setProcessTypeId(updated.getProcessTypeId() != null
                ? updated.getProcessTypeId() : existing.getProcessTypeId());
        def.setDescription(updated.getDescription() != null
                ? updated.getDescription() : existing.getDescription());
        templateDefRepository.updateById(def);
    }

    private record ListingAssessment(
            Set<Long> initiable,
            Map<Long, ProcessTemplatePublication> publications,
            Map<Long, PublicationVerifier.Verdict> verdicts) {
    }
}
