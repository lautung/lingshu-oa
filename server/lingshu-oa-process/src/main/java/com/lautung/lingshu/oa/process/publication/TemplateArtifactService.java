package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.OaBusinessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.model.process.ProcessTemplatePublication;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition;
import com.lautung.lingshu.oa.process.design.VisualBpmnGenerator;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshotService;
import com.lautung.lingshu.oa.process.repository.OaBusinessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateDefRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplatePublicationRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 审批模板产物导出/原件下载（#583，ADR 0093/0094）：保留原始设计定义与实际部署产物，
 * 可视化版本导出生成产物（已发布版本返回冻结发布产物，未发布版本按已保存设计确定性生成），
 * 上传版本下载上传原件。读取前做内容寻址与冻结证据校验，失败明确拒绝、不重新解释旧设计。
 */
@Service
public class TemplateArtifactService {

    private final OaProcessTemplateRepository templateRepository;
    private final OaProcessTemplateDefRepository templateDefRepository;
    private final OaProcessTemplatePublicationRepository publicationRepository;
    private final OaBusinessTemplateRepository businessTemplateRepository;
    private final ProcessDefinitionStorage processDefinitionStorage;
    private final PublicationVerifier publicationVerifier;
    private final ConditionSnapshotService conditionSnapshotService;

    public TemplateArtifactService(
            OaProcessTemplateRepository templateRepository,
            OaProcessTemplateDefRepository templateDefRepository,
            OaProcessTemplatePublicationRepository publicationRepository,
            OaBusinessTemplateRepository businessTemplateRepository,
            ProcessDefinitionStorage processDefinitionStorage,
            PublicationVerifier publicationVerifier,
            ConditionSnapshotService conditionSnapshotService) {
        this.templateRepository = templateRepository;
        this.templateDefRepository = templateDefRepository;
        this.publicationRepository = publicationRepository;
        this.businessTemplateRepository = businessTemplateRepository;
        this.processDefinitionStorage = processDefinitionStorage;
        this.publicationVerifier = publicationVerifier;
        this.conditionSnapshotService = conditionSnapshotService;
    }

    /** 导出可视化版本生成产物：已发布版本返回冻结发布产物，未发布版本按设计确定性生成。 */
    public ArtifactFile exportGenerated(Long versionId) {
        ProcessTemplate version = requireVersion(versionId);
        if (!ApprovalTemplateSupport.来源_可视化.equals(version.getProcessSource())) {
            throw new BusinessException(201, "仅可视化版本支持导出生成产物");
        }
        if (ApprovalTemplateSupport.canInitiate(version.getStatus())) {
            ProcessTemplatePublication publication = publicationRepository
                    .findByTemplateId(version.getId()).orElse(null);
            String problem = publicationVerifier.evidenceProblem(version, publication);
            if (problem != null) {
                throw new BusinessException(201, problem);
            }
            return new ArtifactFile(fileName(publication.getProcessDefinitionKey()),
                    readStored(publication.getArtifactPath(), "发布流程 zip"));
        }
        return generateVisualArtifact(version);
    }

    /** 下载上传版本原件（上传的流程 zip 原始内容，不合成审批人 sidecar）。 */
    public ArtifactFile downloadOriginal(Long versionId) {
        ProcessTemplate version = requireVersion(versionId);
        if (!ApprovalTemplateSupport.来源_上传.equals(version.getProcessSource())) {
            throw new BusinessException(201, "仅上传版本支持下载上传原件");
        }
        String path = version.getProcessDefinitionPath();
        if (!StringUtils.hasText(path)) {
            throw new BusinessException(201, "流程 zip 不存在或无法读取");
        }
        return new ArtifactFile(fileName(version.getProcessDefinitionKey()),
                readContentAddressed(path, "流程 zip"));
    }

    private ProcessTemplate requireVersion(Long versionId) {
        ProcessTemplate version = versionId == null ? null : templateRepository.getById(versionId);
        if (version == null) {
            throw new BusinessException(201, "审批模板版本不存在");
        }
        return version;
    }

    private ArtifactFile generateVisualArtifact(ProcessTemplate version) {
        List<ConditionFieldDefinition> catalog = conditionSnapshotService.catalogFor(
                version, resolveBusinessType(version));
        ProcessDesignDefinition.Definition definition;
        try {
            definition = ProcessDesignDefinition.requirePublishable(
                    version.getDesignDefinition(), catalog);
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(201, invalid.getMessage());
        }
        List<ProcessDesignDefinition.Node> approvals =
                ProcessDesignDefinition.approvalNodes(definition.nodes());
        String key = ApprovalTemplateSupport.visualProcessDefinitionKey(
                version.getId(), version.getVersionNo());
        try {
            byte[] baseZip = VisualBpmnGenerator.toZipBytes(key, definition);
            List<BpmnUserTasks.UserTaskRef> userTasks = BpmnUserTasks.parse(baseZip, key);
            List<ApproverSidecar.SidecarRule> sidecarRules = new ArrayList<>(approvals.size());
            for (ProcessDesignDefinition.Node node : approvals) {
                ProcessDesignDefinition.SelfApproval selfApproval = node.selfApproval() == null
                        ? ProcessDesignDefinition.SelfApproval.DEFAULT : node.selfApproval();
                sidecarRules.add(new ApproverSidecar.SidecarRule(
                        node.id(),
                        node.approver().sourceType(),
                        node.approver().targetId(),
                        orderOf(node.id(), userTasks),
                        selfApproval.mode(),
                        selfApproval.transferUser()));
            }
            byte[] synthesized = ApproverSidecar.synthesize(baseZip, key, sidecarRules);
            List<ConditionNodeRules> conditionRules = ProcessDesignDefinition.conditionRules(definition);
            synthesized = ConditionSidecar.synthesize(synthesized, key, conditionRules);
            return new ArtifactFile(fileName(key), synthesized);
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(201, invalid.getMessage());
        } catch (IOException failure) {
            throw new BusinessException(201, "可视化流程生成失败");
        }
    }

    private static int orderOf(String taskKey, List<BpmnUserTasks.UserTaskRef> userTasks) {
        for (int index = 0; index < userTasks.size(); index++) {
            if (userTasks.get(index).key().equals(taskKey)) {
                return index + 1;
            }
        }
        return 0;
    }

    private String resolveBusinessType(ProcessTemplate version) {
        ProcessTemplateDef def = version.getTemplateId() == null
                ? null : templateDefRepository.getById(version.getTemplateId());
        if (def != null && ApprovalTemplateSupport.isBusinessPurpose(def.getPurpose())
                && StringUtils.hasText(def.getBusinessType())) {
            return def.getBusinessType();
        }
        Long templateId = version.getTemplateId() != null
                ? version.getTemplateId() : version.getId();
        return businessTemplateRepository.listAll().stream()
                .filter(mapping -> templateId.equals(mapping.getProcessTemplateId())
                        || (version.getId() != null
                        && version.getId().equals(mapping.getProcessTemplateId())))
                .map(OaBusinessTemplate::getBusinessType)
                .filter(StringUtils::hasText)
                .findFirst()
                .orElse(null);
    }

    private byte[] readContentAddressed(String path, String label) {
        String sha256;
        try {
            sha256 = processDefinitionStorage.sha256(path);
        } catch (IOException missing) {
            throw new BusinessException(201, label + "不存在或无法读取");
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(201, label + "路径无效");
        }
        if (!processDefinitionStorage.isContentAddressedPath(path, sha256)) {
            throw new BusinessException(201, label + "路径必须由内容摘要确定");
        }
        return readStored(path, label);
    }

    private byte[] readStored(String path, String label) {
        try (InputStream content = processDefinitionStorage.open(path)) {
            if (content == null) {
                throw new BusinessException(201, label + "不存在或无法读取");
            }
            return content.readAllBytes();
        } catch (IOException missing) {
            throw new BusinessException(201, label + "不存在或无法读取");
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(201, label + "路径无效");
        }
    }

    private static String fileName(String processDefinitionKey) {
        String base = StringUtils.hasText(processDefinitionKey) ? processDefinitionKey.trim() : "process";
        String safe = base.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.isEmpty() || safe.equals(".") || safe.equals("..")) {
            safe = "process";
        }
        return safe + ".zip";
    }

    /** 导出的流程 zip 产物：文件名与原始字节。 */
    public record ArtifactFile(String fileName, byte[] content) {
    }
}
