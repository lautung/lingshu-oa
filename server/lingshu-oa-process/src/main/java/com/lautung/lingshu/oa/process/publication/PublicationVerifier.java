package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplatePublication;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.deployment.ProcessDeploymentEngine;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 发布判定 module（#175/#189，ADR 0003）：只回答一个问题——
 * 「这份审批模板的发布证据与引擎绑定当前是否可用、什么理由」。
 * 发布、恢复、可发起共用同一判定；恢复不得猜测原版本，证据不足时拒绝发起与恢复。
 *
 * <p>判定结果 {@link Verdict} 分两部分：证据问题理由（沿用既有对外原文，null 表示无问题）
 * 与绑定三态（定义缺失 / 绑定不一致+内部理由 / 可用）。两类问题由读侧消费方归并成
 * 同一条对外文案，本 module 不抛业务异常、不暴露 Flowable 类型：引擎交互只走
 * {@link ProcessDeploymentEngine} port（部署动作的 Flowable 触点在 adapter，
 * 审批运行时触点仍是 {@code com.lautung.lingshu.oa.process.ProcessEngineApproval}）。
 */
@Component
public class PublicationVerifier {

    /**
     * 绑定不一致的内部理由标记：只作 verdict 内部区分，不对外出现——
     * 「已绑定的流程定义当前不可用」降为内部理由标记（#189）。
     */
    private static final String UNUSABLE_BINDING = "已绑定的流程定义当前不可用";

    private final ProcessDefinitionStorage processDefinitionStorage;
    private final ProcessDeploymentEngine deploymentEngine;

    public PublicationVerifier(
            ProcessDefinitionStorage processDefinitionStorage,
            ProcessDeploymentEngine deploymentEngine) {
        this.processDefinitionStorage = processDefinitionStorage;
        this.deploymentEngine = deploymentEngine;
    }

    /**
     * 仅核验发布证据（产物路径/摘要/流程定义 key/冻结 zip 内容），不查引擎绑定。
     * 返回 null 表示证据可靠；供产物导出等只依赖冻结证据的场景复用同一判定。
     */
    public String evidenceProblem(ProcessTemplate template, ProcessTemplatePublication publication) {
        return evidenceProblem(template, publication, true);
    }

    /**
     * 判定这份模板的发布证据与引擎绑定。证据有问题时不查引擎（binding 为 null）；
     * 绑定可用时携带引擎侧定义快照。
     */
    public Verdict verify(ProcessTemplate template, ProcessTemplatePublication publication) {
        String evidenceProblem = evidenceProblem(template, publication, true);
        if (evidenceProblem != null) {
            return new Verdict(evidenceProblem, null);
        }
        return new Verdict(null, binding(publication, deploymentEngine::definitionById));
    }

    /**
     * 列表/可发起清单的批量判定：发布记录与引擎定义都由调用方按页批量取回，
     * 证据只做轻量存在性检查（不逐模板重算 zip 摘要；发起/恢复仍走完整校验）。
     * 返回按模板 id 索引的判定；证据有问题的模板不查引擎。调用方保证
     * publicationsByTemplateId 只含本批模板。
     */
    public Map<Long, Verdict> verifyForListing(
            Collection<ProcessTemplate> templates,
            Map<Long, ProcessTemplatePublication> publicationsByTemplateId) {
        Map<Long, String> evidenceByTemplate = new LinkedHashMap<>();
        Set<String> definitionIds = new LinkedHashSet<>();
        for (ProcessTemplate template : templates) {
            ProcessTemplatePublication publication = publicationsByTemplateId.get(template.getId());
            String evidenceProblem = evidenceProblem(template, publication, false);
            evidenceByTemplate.put(template.getId(), evidenceProblem);
            if (evidenceProblem == null && StringUtils.hasText(publication.getProcessDefinitionId())) {
                definitionIds.add(publication.getProcessDefinitionId());
            }
        }
        Map<String, ProcessDeploymentEngine.DefinitionSnapshot> definitions = new LinkedHashMap<>();
        if (!definitionIds.isEmpty()) {
            for (ProcessDeploymentEngine.DefinitionSnapshot definition
                    : deploymentEngine.definitionsByIds(definitionIds)) {
                definitions.put(definition.id(), definition);
            }
        }
        Map<Long, Verdict> verdicts = new LinkedHashMap<>();
        for (ProcessTemplate template : templates) {
            String evidenceProblem = evidenceByTemplate.get(template.getId());
            if (evidenceProblem != null) {
                verdicts.put(template.getId(), new Verdict(evidenceProblem, null));
            } else {
                ProcessTemplatePublication publication = publicationsByTemplateId.get(template.getId());
                verdicts.put(template.getId(), new Verdict(null, binding(publication, definitions::get)));
            }
        }
        return verdicts;
    }

    /**
     * 发布证据问题理由，原文沿用既有判定：null 表示证据可靠。
     */
    private String evidenceProblem(
            ProcessTemplate template, ProcessTemplatePublication publication, boolean verifyArtifactChecksum) {
        if (publication == null) return "缺少原发布内容的可靠绑定";
        if (!StringUtils.hasText(publication.getArtifactPath())) return "缺少发布产物路径";
        if (!StringUtils.hasText(publication.getArtifactSha256())) return "缺少发布产物校验值";
        if (!processDefinitionStorage.isContentAddressedPath(
                publication.getArtifactPath(), publication.getArtifactSha256())) return "发布产物路径与校验值不一致";
        if (!StringUtils.hasText(publication.getProcessDefinitionKey())
                || !publication.getProcessDefinitionKey().equals(template.getProcessDefinitionKey())) return "流程定义 key 与模板记录不一致";
        if (verifyArtifactChecksum) {
            try {
                if (!processDefinitionStorage.matchesSha256(publication.getArtifactPath(), publication.getArtifactSha256())) {
                    return "发布流程 zip 缺失或内容已变化";
                }
            } catch (IOException | IllegalArgumentException e) {
                return "发布流程 zip 无法读取";
            }
            return null;
        }
        try {
            if (!processDefinitionStorage.exists(publication.getArtifactPath())) {
                return "发布流程 zip 缺失或内容已变化";
            }
        } catch (IllegalArgumentException e) {
            return "发布流程 zip 无法读取";
        }
        return null;
    }

    /**
     * 绑定三态：按记录的 definitionId 查引擎定义；记录的部署 id 缺失不算不一致
     * （切库恢复按可靠依据回填，ADR 0003），与引擎不一致或已挂起才算。
     */
    private Binding binding(
            ProcessTemplatePublication publication,
            Function<String, ProcessDeploymentEngine.DefinitionSnapshot> definitions) {
        if (!StringUtils.hasText(publication.getProcessDefinitionId())) {
            return new Binding.DefinitionMissing();
        }
        ProcessDeploymentEngine.DefinitionSnapshot definition =
                definitions.apply(publication.getProcessDefinitionId());
        if (definition == null) {
            return new Binding.DefinitionMissing();
        }
        if (!publication.getProcessDefinitionKey().equals(definition.key())
                || (StringUtils.hasText(publication.getDeploymentId())
                && !publication.getDeploymentId().equals(definition.deploymentId()))
                || definition.suspended()) {
            return new Binding.Inconsistent(UNUSABLE_BINDING);
        }
        return new Binding.Usable(new Definition(
                definition.id(), definition.key(), definition.deploymentId(), definition.suspended()));
    }

    /**
     * 判定结果：证据问题理由 + 绑定三态。证据有问题时 binding 为 null。
     */
    public record Verdict(String evidenceProblem, Binding binding) {

        /** 证据可靠且绑定可用；发起解析与可用性标注以此为准。 */
        public boolean usable() {
            return evidenceProblem == null && binding instanceof Binding.Usable;
        }

        /** 绑定可用时的引擎侧定义；不可用时为 null。 */
        public Definition definition() {
            return binding instanceof Binding.Usable usable ? usable.definition() : null;
        }
    }

    /** 绑定三态：定义缺失 / 绑定不一致+理由 / 可用。 */
    public sealed interface Binding {

        /** 记录的 definitionId 缺失，或引擎里查不到这份定义。 */
        record DefinitionMissing() implements Binding {
        }

        /**
         * 引擎定义与发布绑定不一致（key 不一致、部署 id 不一致或已挂起）；
         * reason 是内部理由标记，不对外出现。
         */
        record Inconsistent(String reason) implements Binding {
        }

        /** 绑定可用，携带引擎侧定义。 */
        record Usable(Definition definition) implements Binding {
        }
    }

    /** 绑定可用时的流程定义快照：id / key / deploymentId / suspended。 */
    public record Definition(String id, String key, String deploymentId, boolean suspended) {
    }
}
