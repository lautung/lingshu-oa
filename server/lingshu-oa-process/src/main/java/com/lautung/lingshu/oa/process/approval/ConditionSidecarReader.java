package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.process.publication.ConditionSidecar;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.repository.ProcessDefinition;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;

/**
 * 读部署里冻结的 {@code oa-conditions.json} sidecar（#576）：运行时条件判断只认发布时冻结的
 * 条件规则，不读「当前模板」的设计定义。sidecar 损坏显式失败，不静默回退默认分支。
 */
@Component
public class ConditionSidecarReader {

    private final RepositoryService repositoryService;

    public ConditionSidecarReader(RepositoryService repositoryService) {
        this.repositoryService = repositoryService;
    }

    public List<ConditionNodeRules> frozenRules(String processDefinitionId) {
        if (!StringUtils.hasText(processDefinitionId)) {
            return List.of();
        }
        ProcessDefinition definition = repositoryService.createProcessDefinitionQuery()
                .processDefinitionId(processDefinitionId)
                .singleResult();
        if (definition == null) {
            return List.of();
        }
        try (InputStream resource = repositoryService.getResourceAsStream(
                definition.getDeploymentId(), ConditionSidecar.SIDECAR_ENTRY)) {
            if (resource == null) {
                return List.of();
            }
            return ConditionSidecar.parse(resource);
        } catch (IOException e) {
            throw new IllegalArgumentException("oa-conditions.json 无法读取", e);
        } catch (org.flowable.common.engine.api.FlowableObjectNotFoundException missingSidecar) {
            return List.of();
        }
    }

    public Optional<ConditionNodeRules> frozenRule(String processDefinitionId, String conditionNodeId) {
        if (!StringUtils.hasText(conditionNodeId)) {
            return Optional.empty();
        }
        return frozenRules(processDefinitionId).stream()
                .filter(rules -> conditionNodeId.equals(rules.nodeId()))
                .findFirst();
    }
}
