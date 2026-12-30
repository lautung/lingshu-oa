package com.lautung.lingshu.oa.process.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessApproverRule;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.approval.ApproverSourceType;
import com.lautung.lingshu.oa.process.approval.SelfApprovalMode;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition;
import com.lautung.lingshu.oa.process.cc.CarbonCopyRecipient;
import com.lautung.lingshu.oa.process.publication.BpmnUserTasks;
import com.lautung.lingshu.oa.process.publication.ProcessTemplatePublishScheduleService;
import com.lautung.lingshu.oa.process.repository.OaProcessApproverRuleRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplatePublishScheduleRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import com.lautung.lingshu.oa.process.service.OaProcessApproverRuleService;
import com.lautung.lingshu.oa.vo.process.ApproverRuleRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OaProcessApproverRuleServiceImpl implements OaProcessApproverRuleService {

    private final OaProcessApproverRuleRepository ruleRepository;
    private final OaProcessTemplateRepository templateRepository;
    private final ProcessDefinitionStorage processDefinitionStorage;
    private final ProcessOrgReadRepository orgReadRepository;
    private final OaProcessTemplatePublishScheduleRepository publishScheduleRepository;

    public OaProcessApproverRuleServiceImpl(
            OaProcessApproverRuleRepository ruleRepository,
            OaProcessTemplateRepository templateRepository,
            ProcessDefinitionStorage processDefinitionStorage,
            ProcessOrgReadRepository orgReadRepository,
            OaProcessTemplatePublishScheduleRepository publishScheduleRepository) {
        this.ruleRepository = ruleRepository;
        this.templateRepository = templateRepository;
        this.processDefinitionStorage = processDefinitionStorage;
        this.orgReadRepository = orgReadRepository;
        this.publishScheduleRepository = publishScheduleRepository;
    }

    @Override
    public List<ProcessApproverRule> findRules(Long templateId) {
        if (templateId == null) {
            return List.of();
        }
        return ruleRepository.listByTemplateId(templateId);
    }

    @Override
    public Map<Long, List<ProcessApproverRule>> findRulesByTemplateIds(
            java.util.Collection<Long> templateIds) {
        if (templateIds == null || templateIds.isEmpty()) {
            return Map.of();
        }
        return ruleRepository.listByTemplateIds(templateIds).stream()
                .collect(Collectors.groupingBy(ProcessApproverRule::getProcessTemplateId));
    }

    @Override
    public List<BpmnUserTasks.UserTaskRef> findUserTasks(ProcessTemplate template) {
        if (template == null || !StringUtils.hasText(template.getProcessDefinitionPath())) {
            return List.of();
        }
        try {
            return BpmnUserTasks.parse(readZip(template.getProcessDefinitionPath()),
                    template.getProcessDefinitionKey());
        } catch (IllegalArgumentException unparsable) {
            // 解析不出 BPMN 的 zip 可以保存（配置页拿不到节点清单），发布时拒绝。
            return List.of();
        }
    }

    @Override
    public RuleConfig readConfig(Long templateId) {
        ProcessTemplate template = requireTemplate(templateId);
        return new RuleConfig(findUserTasks(template), findRules(templateId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void replaceRules(Long templateId, List<ApproverRuleRequest> requests) {
        List<ApproverRuleRequest> lines = requests == null ? List.of() : requests;
        for (ApproverRuleRequest request : lines) {
            if (request == null) {
                throw new BusinessException(201, "审批节点配置不能为空");
            }
        }
        // 与 publish 共用模板行锁：获锁前不做非锁读（CODING_STANDARDS 事务纪律）。
        ProcessTemplate template = requireTemplateForUpdate(templateId);
        if (!ApprovalTemplateSupport.canWrite(template.getStatus())) {
            throw new BusinessException(201, "已发布的审批模板不能修改审批人规则");
        }
        if (publishScheduleRepository.findPendingByVersionId(templateId).isPresent()) {
            throw new BusinessException(201, ProcessTemplatePublishScheduleService.LOCK_EDIT_MESSAGE);
        }
        List<BpmnUserTasks.UserTaskRef> userTasks = findUserTasks(template);
        Map<String, String> nodeNames = nodeNames(userTasks);

        // 每节点单选来源：重复节点先于逐行目标校验暴露。
        Set<String> seenKeys = new HashSet<>();
        for (ApproverRuleRequest request : lines) {
            if (!StringUtils.hasText(request.getTaskDefinitionKey())) {
                throw new BusinessException(201, "审批节点不能为空");
            }
            if (!seenKeys.add(request.getTaskDefinitionKey())) {
                throw new BusinessException(201, "审批节点[" + request.getTaskDefinitionKey() + "]重复配置");
            }
        }

        List<ProcessApproverRule> rules = new ArrayList<>();
        for (ApproverRuleRequest request : lines) {
            String key = request.getTaskDefinitionKey();
            if (!nodeNames.containsKey(key)) {
                throw new BusinessException(201, "审批节点[" + key + "]不存在于流程 zip");
            }
            ApproverSourceType sourceType = ApproverSourceType.of(request.getSourceType());
            if (sourceType == null) {
                throw new BusinessException(201, "审批人来源类型无效");
            }
            Long targetId = requireTarget(sourceType, key, nodeNames.get(key), request.getTargetId());
            ProcessApproverRule rule = new ProcessApproverRule();
            rule.setProcessTemplateId(templateId);
            rule.setTaskDefinitionKey(key);
            rule.setSourceType(sourceType.name());
            rule.setTargetId(targetId);
            rules.add(rule);
        }
        ruleRepository.deleteByTemplateId(templateId);
        rules.forEach(ruleRepository::save);
    }

    @Override
    public void validateForPublish(List<BpmnUserTasks.UserTaskRef> userTasks, List<ProcessApproverRule> rules) {
        if (userTasks == null || userTasks.isEmpty()) {
            throw new BusinessException(201, "流程 zip 里没有任何 userTask 节点，无法发布");
        }
        Map<String, BpmnUserTasks.UserTaskRef> taskIndex = userTasks.stream()
                .collect(Collectors.toMap(BpmnUserTasks.UserTaskRef::key, Function.identity(), (first, second) -> first));
        Map<String, String> nodeNames = nodeNames(userTasks);

        for (BpmnUserTasks.UserTaskRef task : userTasks) {
            boolean coveredByRule = rules.stream()
                    .anyMatch(rule -> task.key().equals(rule.getTaskDefinitionKey()));
            if (!coveredByRule && !StringUtils.hasText(task.assignee())) {
                throw new BusinessException(201, "审批节点[" + displayName(task) + "]缺少审批人来源（配置审批人规则或流程 assignee）");
            }
        }
        for (ProcessApproverRule rule : rules) {
            String key = rule.getTaskDefinitionKey();
            BpmnUserTasks.UserTaskRef task = taskIndex.get(key);
            if (task == null) {
                throw new BusinessException(201, "审批节点[" + key + "]不存在于流程 zip");
            }
            ApproverSourceType sourceType = ApproverSourceType.of(rule.getSourceType());
            requireTarget(sourceType, key, nodeNames.get(key), rule.getTargetId());
        }
    }

    @Override
    public void validateSelfApprovalTargets(ProcessDesignDefinition.Definition definition) {
        for (ProcessDesignDefinition.Node node : ProcessDesignDefinition.approvalNodes(definition.nodes())) {
            ProcessDesignDefinition.SelfApproval selfApproval = node.selfApproval();
            if (selfApproval == null
                    || SelfApprovalMode.of(selfApproval.mode()) != SelfApprovalMode.TRANSFER) {
                continue;
            }
            if (selfApproval.transferUser() == null
                    || orgReadRepository.findEnabledUsernameById(selfApproval.transferUser()).isEmpty()) {
                throw new BusinessException(201, "审批节点[" + node.name() + "]的转交人不存在或已停用");
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeAll(Long templateId) {
        ruleRepository.deleteByTemplateId(templateId);
    }

    @Override
    public void copyRules(Long sourceTemplateId, Long targetTemplateId) {
        if (sourceTemplateId == null || targetTemplateId == null) {
            return;
        }
        for (ProcessApproverRule source : ruleRepository.listByTemplateId(sourceTemplateId)) {
            ProcessApproverRule copy = new ProcessApproverRule();
            copy.setProcessTemplateId(targetTemplateId);
            copy.setTaskDefinitionKey(source.getTaskDefinitionKey());
            copy.setSourceType(source.getSourceType());
            copy.setTargetId(source.getTargetId());
            ruleRepository.save(copy);
        }
    }

    /**
     * 规则目标选项（#286）：模板设置页目标下拉的专用只读投影，不再借道系统管理的
     * 角色全量与岗位选项端点。口径与 {@link #requireTarget} 的保存/发布校验一致：
     * 角色未删（sys_role 无停用档），岗位启用且未删。
     */
    @Override
    public RuleTargets findRuleTargets() {
        List<CarbonCopyRecipient> roles = orgReadRepository.listAliveRoles().stream()
                .map(role -> new CarbonCopyRecipient(role.getId(), role.getRoleName()))
                .toList();
        List<CarbonCopyRecipient> posts = orgReadRepository.listEnabledPosts().stream()
                .map(post -> new CarbonCopyRecipient(post.getId(), post.getName()))
                .toList();
        List<CarbonCopyRecipient> users = orgReadRepository.listEnabledUsers().stream()
                .map(user -> new CarbonCopyRecipient(user.getId(), user.getName()))
                .toList();
        return new RuleTargets(roles, posts, users);
    }

    /**
     * 来源目标的存在性与启用校验（保存与发布共用同一道门）：部门负责人按发起人
     * 所在部门解析，不指定目标；角色必须存在未删；岗位必须存在且启用。
     */
    private Long requireTarget(
            ApproverSourceType sourceType, String key, String nodeName, Long targetId) {
        String node = nodeName != null ? nodeName : key;
        return switch (sourceType) {
            case USER -> {
                if (targetId == null || orgReadRepository.findEnabledUsernameById(targetId).isEmpty()) {
                    throw new BusinessException(201, "审批节点[" + node + "]的指定人员不存在或已停用");
                }
                yield targetId;
            }
            case DEPT_LEADER -> {
                if (targetId != null) {
                    throw new BusinessException(201, "部门负责人来源按发起人所在部门解析，不指定目标");
                }
                yield null;
            }
            case OLD_DEPT_LEADER -> {
                if (targetId != null) {
                    throw new BusinessException(201, "原部门负责人来源按员工原部门解析，不指定目标");
                }
                yield null;
            }
            case NEW_DEPT_LEADER -> {
                if (targetId != null) {
                    throw new BusinessException(201, "目标部门负责人来源按目标部门解析，不指定目标");
                }
                yield null;
            }
            case ROLE -> {
                // sys_role 无停用档（只有 is_deleted），「已停用」只对岗位成立（ADR 0043 口径精神）。
                if (targetId == null || orgReadRepository.countAliveRole(targetId) == 0) {
                    throw new BusinessException(201, "审批节点[" + node + "]的角色不存在");
                }
                yield targetId;
            }
            case POST -> {
                if (targetId == null || orgReadRepository.countEnabledPost(targetId) == 0) {
                    throw new BusinessException(201, "审批节点[" + node + "]的岗位不存在或已停用");
                }
                yield targetId;
            }
        };
    }

    private ProcessTemplate requireTemplate(Long templateId) {
        if (templateId == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        ProcessTemplate template = templateRepository.getById(templateId);
        if (template == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        return template;
    }

    private ProcessTemplate requireTemplateForUpdate(Long templateId) {
        if (templateId == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        ProcessTemplate template = templateRepository.findByIdForUpdate(templateId).orElse(null);
        if (template == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        return template;
    }

    private Map<String, String> nodeNames(List<BpmnUserTasks.UserTaskRef> userTasks) {
        return userTasks.stream()
                .collect(Collectors.toMap(BpmnUserTasks.UserTaskRef::key,
                        task -> task.name() == null ? task.key() : task.name(),
                        (first, second) -> first));
    }

    private static String displayName(BpmnUserTasks.UserTaskRef task) {
        return StringUtils.hasText(task.name()) ? task.name() : task.key();
    }

    private byte[] readZip(String relativePath) {
        try {
            var content = processDefinitionStorage.open(relativePath);
            if (content == null) {
                throw new IllegalArgumentException(BpmnUserTasks.NO_BPMN_MESSAGE);
            }
            return content.readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException(BpmnUserTasks.NO_BPMN_MESSAGE, e);
        }
    }
}
