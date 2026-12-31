package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessApproverRule;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.model.process.ProcessTemplateSimulation;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.ContentDigest;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.approval.ApproverSourceType;
import com.lautung.lingshu.oa.process.approval.SelfApprovalMode;
import com.lautung.lingshu.oa.process.design.ConditionReachability;
import com.lautung.lingshu.oa.process.design.DesignText;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition;
import com.lautung.lingshu.oa.process.design.VisualBpmnGenerator;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshotService;
import com.lautung.lingshu.oa.process.design.condition.FormFieldExtractor;
import com.lautung.lingshu.oa.process.repository.OaBusinessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateDefRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateSimulationRepository;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import com.lautung.lingshu.oa.process.service.OaProcessApproverRuleService;
import com.lautung.lingshu.oa.process.simulation.SimulationFingerprint;
import com.lautung.lingshu.oa.vo.process.PublishCheckBranchVo;
import com.lautung.lingshu.oa.vo.process.PublishCheckCoverageVo;
import com.lautung.lingshu.oa.vo.process.PublishCheckIssueVo;
import com.lautung.lingshu.oa.vo.process.PublishCheckStatsVo;
import com.lautung.lingshu.oa.vo.process.PublishCheckVo;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 审批模板发布检查唯一入口（#582，ADR 0095）：按已保存的未发布版本重新计算
 * 阻断错误 / 风险警告 / 普通提示、节点/最长路径/分支统计与模拟分支覆盖。
 *
 * <p>可视化版本必须存在与当前内容指纹一致的成功模拟；流程、条件、审批人或相关字段变更后
 * 指纹变化，旧模拟失效并阻断发布。上传版本免业务路径模拟，沿用独立发布校验。
 *
 * <p>阻断错误服务端强制，不可用确认绕过；风险警告必须由发布人逐项确认，确认项是警告的
 * 稳定 code，发布请求携带的集合必须与当前警告集合完全一致（警告变化或内容变化后旧确认失效）。
 */
@Service
public class PublishCheckService {

    public static final String LEVEL_BLOCKING = "blocking";
    public static final String LEVEL_WARNING = "warning";
    public static final String LEVEL_INFO = "info";

    private static final String SOURCE_VISUAL = ApprovalTemplateSupport.来源_可视化;
    private static final int MAX_PATH_ENUMERATION = 128;
    private static final int MAX_PATH_WARNINGS = 20;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OaProcessTemplateRepository templateRepository;
    private final OaProcessTemplateDefRepository templateDefRepository;
    private final OaBusinessTemplateRepository businessTemplateRepository;
    private final OaProcessTemplateSimulationRepository simulationRepository;
    private final ProcessOrgReadRepository orgReadRepository;
    private final ConditionSnapshotService conditionSnapshotService;
    private final OaProcessApproverRuleService approverRuleService;
    private final ProcessDefinitionStorage processDefinitionStorage;
    private final VersionDiffService versionDiffService;

    public PublishCheckService(
            OaProcessTemplateRepository templateRepository,
            OaProcessTemplateDefRepository templateDefRepository,
            OaBusinessTemplateRepository businessTemplateRepository,
            OaProcessTemplateSimulationRepository simulationRepository,
            ProcessOrgReadRepository orgReadRepository,
            ConditionSnapshotService conditionSnapshotService,
            OaProcessApproverRuleService approverRuleService,
            ProcessDefinitionStorage processDefinitionStorage,
            VersionDiffService versionDiffService) {
        this.templateRepository = templateRepository;
        this.templateDefRepository = templateDefRepository;
        this.businessTemplateRepository = businessTemplateRepository;
        this.simulationRepository = simulationRepository;
        this.orgReadRepository = orgReadRepository;
        this.conditionSnapshotService = conditionSnapshotService;
        this.approverRuleService = approverRuleService;
        this.processDefinitionStorage = processDefinitionStorage;
        this.versionDiffService = versionDiffService;
    }

    /** 读取并检查指定版本（发布检查接口）。不存在或已发布时抛 201。 */
    public PublishCheckVo check(Long versionId) {
        ProcessTemplate version = versionId == null ? null : templateRepository.getById(versionId);
        if (version == null) {
            throw new BusinessException(201, "审批模板版本不存在");
        }
        if (!ApprovalTemplateSupport.canWrite(version.getStatus())) {
            throw new BusinessException(201, "已发布的审批模板不能再发布");
        }
        ProcessTemplateDef def = version.getTemplateId() == null
                ? null : templateDefRepository.getById(version.getTemplateId());
        return check(version, def);
    }

    /** 按给定已保存版本计算发布检查（发布与检查接口共用同一判定）。 */
    public PublishCheckVo check(ProcessTemplate version, ProcessTemplateDef def) {
        PublishCheckVo vo = new PublishCheckVo();
        vo.setVersionId(version == null ? null : version.getId());
        vo.setTemplateId(version == null ? null : version.getTemplateId());
        vo.setVersionNo(version == null ? null : version.getVersionNo());
        vo.setRevision(version == null || version.getRevision() == null ? 0 : version.getRevision());
        String source = version == null ? null : version.getProcessSource();
        vo.setProcessSource(source);
        addPurposeBlocking(def, vo);
        List<ConditionFieldDefinition> catalog = List.of();
        if (SOURCE_VISUAL.equals(source)) {
            String businessType = resolveBusinessType(version, def);
            catalog = conditionSnapshotService.catalogFor(version, businessType);
            checkVisual(version, def, vo, catalog, businessType);
        } else {
            checkUpload(version, vo);
        }
        vo.setDiff(versionDiffService.diff(version, def, catalog));
        vo.setWarningFingerprint(warningFingerprint(vo.getWarnings()));
        boolean warningsClear = vo.getWarnings().isEmpty();
        vo.setCanPublish(vo.getBlocking().isEmpty() && vo.isSimulationValid() && warningsClear);
        return vo;
    }

    /**
     * 发布前强制判定：存在阻断错误时抛第一条阻断文案；风险警告未全部确认或确认项与当前警告
     * 集合不一致时拒绝，文案明确指出未确认/已变化。
     */
    public void assertPublishable(PublishCheckVo check, List<String> confirmedWarnings) {
        if (!check.getBlocking().isEmpty()) {
            throw new BusinessException(201, check.getBlocking().get(0).getMessage());
        }
        Set<String> currentCodes = new LinkedHashSet<>();
        for (PublishCheckIssueVo warning : check.getWarnings()) {
            if (StringUtils.hasText(warning.getCode())) {
                currentCodes.add(warning.getCode());
            }
        }
        Set<String> confirmed = normalizeCodes(confirmedWarnings);
        List<String> missing = currentCodes.stream().filter(code -> !confirmed.contains(code)).toList();
        if (!missing.isEmpty()) {
            String messages = check.getWarnings().stream()
                    .filter(warning -> missing.contains(warning.getCode()))
                    .map(PublishCheckIssueVo::getMessage)
                    .distinct()
                    .collect(Collectors.joining("；"));
            throw new BusinessException(201, "存在未确认的风险警告，请确认后发布：" + messages);
        }
        List<String> stale = confirmed.stream().filter(code -> !currentCodes.contains(code)).toList();
        if (!stale.isEmpty()) {
            throw new BusinessException(201, "风险警告已变化，请重新核对发布检查后再发布");
        }
    }

    /** 当前警告的稳定 code 列表（按出现顺序去重）。 */
    public static List<String> warningCodes(PublishCheckVo check) {
        if (check == null || check.getWarnings() == null) {
            return List.of();
        }
        return check.getWarnings().stream()
                .map(PublishCheckIssueVo::getCode)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
    }

    // ------------------------------------------------------------------
    // 可视化版本
    // ------------------------------------------------------------------

    private void checkVisual(ProcessTemplate version, ProcessTemplateDef def, PublishCheckVo vo,
                             List<ConditionFieldDefinition> catalog, String businessType) {
        ProcessDesignDefinition.Definition definition = null;
        try {
            definition = ProcessDesignDefinition.parseForSaveModel(version.getDesignDefinition());
        } catch (IllegalArgumentException invalid) {
            addBlocking(vo, "DESIGN_INVALID", invalid.getMessage(), null, null);
        }
        String fingerprint = SimulationFingerprint.compute(version, def, businessType);
        vo.setContentFingerprint(fingerprint);
        if (definition == null) {
            vo.setSimulationValid(false);
            addBlocking(vo, "SIMULATION_MISSING", simulationMissingMessage(), null, null);
            return;
        }
        boolean publishable = true;
        try {
            ProcessDesignDefinition.requirePublishable(version.getDesignDefinition(), catalog);
        } catch (IllegalArgumentException invalid) {
            publishable = false;
            addBlocking(vo, "DESIGN_INVALID", invalid.getMessage(), null, null);
        }
        List<ProcessDesignDefinition.Node> approvals =
                ProcessDesignDefinition.approvalNodes(definition.nodes());
        for (ProcessDesignDefinition.Node node : approvals) {
            try {
                ProcessDesignDefinition.validateApprover(node);
            } catch (IllegalArgumentException invalid) {
                addBlocking(vo, "APPROVER_INVALID", invalid.getMessage(), node.id(), null);
            }
            checkApproverTarget(node, vo);
            checkSelfApprovalWarning(node, vo);
        }
        for (ConditionReachability.Finding finding
                : ConditionReachability.analyze(definition, catalog)) {
            if (ConditionReachability.LEVEL_BLOCKING.equals(finding.level())) {
                addBlocking(vo, "CONDITION_UNREACHABLE", finding.message(),
                        finding.nodeId(), finding.branchId());
            } else if (ConditionReachability.LEVEL_WARNING.equals(finding.level())) {
                addWarning(vo, "CONDITION_OVERLAP:" + finding.nodeId() + ":" + finding.branchId(),
                        finding.message(), finding.nodeId(), finding.branchId());
            }
        }
        ProcessDesignDefinition.approvalFreePath(definition).ifPresent(problem ->
                addBlocking(vo, "NO_APPROVAL_PATH", problem.message(),
                        problem.nodeId(), problem.branchId()));

        vo.setStats(statsOf(definition));
        PublishCheckCoverageVo coverage = emptyCoverage(definition);
        vo.setCoverage(coverage);

        if (publishable) {
            dryRunBpmn(version, definition, approvals, vo);
        }

        List<ProcessTemplateSimulation> allRuns =
                simulationRepository.listByTemplateVersionId(version.getId());
        List<ProcessTemplateSimulation> successful =
                simulationRepository.listSuccessfulWithFingerprint(version.getId(), fingerprint);
        vo.setSimulationValid(!successful.isEmpty());
        if (successful.isEmpty()) {
            addBlocking(vo, "SIMULATION_MISSING", simulationMissingMessage(), null, null);
            fillPathCoverage(coverage, definition, Set.of());
        } else {
            ProcessTemplateSimulation latest = successful.get(successful.size() - 1);
            vo.setSimulationId(latest.getId());
            vo.setSimulationTime(latest.getCreateTime());
            Set<String> simulationSignatures = applyCoverage(coverage, successful);
            List<String> uncoveredPaths =
                    fillPathCoverage(coverage, definition, simulationSignatures);
            addCoverageWarnings(coverage, uncoveredPaths, vo);
            addSimulationWarnings(successful, allRuns, vo);
        }
        addRemovedFieldWarnings(version, def, definition, vo);
        addInfo(vo, "SUMMARY", summaryMessage(vo.getStats()), null, null);
    }

    private void addPurposeBlocking(ProcessTemplateDef def, PublishCheckVo vo) {
        if (def == null || ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose())) {
            addBlocking(vo, "PURPOSE_REQUIRED", "请先确认模板用途，再发布", null, null);
            return;
        }
        if (ApprovalTemplateSupport.isBusinessPurpose(def.getPurpose())
                && !StringUtils.hasText(def.getBusinessType())) {
            addBlocking(vo, "BUSINESS_TYPE_REQUIRED", "业务单据审批必须指定业务类型", null, null);
        }
    }

    private static String simulationMissingMessage() {
        return "可视化版本发布前至少需要一次与当前已保存内容一致的成功模拟，请先成功运行模拟";
    }

    private void checkApproverTarget(ProcessDesignDefinition.Node node, PublishCheckVo vo) {
        ProcessDesignDefinition.Approver approver = node.approver();
        ApproverSourceType sourceType = approver == null || approver.isEmpty()
                ? null : ApproverSourceType.of(approver.sourceType());
        if (sourceType != null && approver.targetId() != null) {
            switch (sourceType) {
                case USER -> {
                    if (orgReadRepository.findEnabledUsernameById(approver.targetId()).isEmpty()) {
                        addBlocking(vo, "APPROVER_INVALID",
                                "审批节点[" + node.name() + "]的指定人员不存在或已停用",
                                node.id(), null);
                    }
                }
                case ROLE -> {
                    if (orgReadRepository.countAliveRole(approver.targetId()) == 0) {
                        addBlocking(vo, "APPROVER_INVALID",
                                "审批节点[" + node.name() + "]的角色不存在", node.id(), null);
                    } else if (orgReadRepository.listRoleMemberUsernames(approver.targetId()).isEmpty()) {
                        addBlocking(vo, "APPROVER_INVALID",
                                "审批节点[" + node.name() + "]确定无人可审：角色没有启用成员",
                                node.id(), null);
                    }
                }
                case POST -> {
                    if (orgReadRepository.countEnabledPost(approver.targetId()) == 0) {
                        addBlocking(vo, "APPROVER_INVALID",
                                "审批节点[" + node.name() + "]的岗位不存在或已停用", node.id(), null);
                    } else if (orgReadRepository.listPostMemberUsernames(approver.targetId()).isEmpty()) {
                        addBlocking(vo, "APPROVER_INVALID",
                                "审批节点[" + node.name() + "]确定无人可审：岗位没有启用成员",
                                node.id(), null);
                    }
                }
                case DEPT_LEADER -> {
                    // 部门负责人按申请人所在部门解析，具体无人由模拟运行暴露（部分无人为警告）。
                }
                case OLD_DEPT_LEADER, NEW_DEPT_LEADER -> {
                    // 调岗原/目标部门负责人按单据员工组织解析（#595），具体无人由模拟运行暴露。
                }
            }
        }
        ProcessDesignDefinition.SelfApproval selfApproval = node.selfApproval();
        if (selfApproval != null
                && SelfApprovalMode.of(selfApproval.mode()) == SelfApprovalMode.TRANSFER
                && selfApproval.transferUser() != null
                && orgReadRepository.findEnabledUsernameById(selfApproval.transferUser()).isEmpty()) {
            addBlocking(vo, "APPROVER_INVALID",
                    "审批节点[" + node.name() + "]的转交人不存在或已停用", node.id(), null);
        }
        checkBackupApproverTarget(node, vo);
    }

    /** 备用审批人（#601）：显式配置时与主审批人同口径校验目标存在/启用；部门负责人按申请人组织解析。 */
    private void checkBackupApproverTarget(ProcessDesignDefinition.Node node, PublishCheckVo vo) {
        if (!node.hasBackupApprover()) {
            return;
        }
        ProcessDesignDefinition.Approver backup = node.backupApprover();
        ApproverSourceType sourceType = backup == null || backup.isEmpty()
                ? null : ApproverSourceType.of(backup.sourceType());
        if (sourceType == null || backup.targetId() == null) {
            return;
        }
        switch (sourceType) {
            case USER -> {
                if (orgReadRepository.findEnabledUsernameById(backup.targetId()).isEmpty()) {
                    addBlocking(vo, "APPROVER_INVALID",
                            "审批节点[" + node.name() + "]的备用审批人指定人员不存在或已停用",
                            node.id(), null);
                }
            }
            case ROLE -> {
                if (orgReadRepository.countAliveRole(backup.targetId()) == 0) {
                    addBlocking(vo, "APPROVER_INVALID",
                            "审批节点[" + node.name() + "]的备用审批人角色不存在", node.id(), null);
                } else if (orgReadRepository.listRoleMemberUsernames(backup.targetId()).isEmpty()) {
                    addBlocking(vo, "APPROVER_INVALID",
                            "审批节点[" + node.name() + "]的备用审批人确定无人可审：角色没有启用成员",
                            node.id(), null);
                }
            }
            case POST -> {
                if (orgReadRepository.countEnabledPost(backup.targetId()) == 0) {
                    addBlocking(vo, "APPROVER_INVALID",
                            "审批节点[" + node.name() + "]的备用审批人岗位不存在或已停用",
                            node.id(), null);
                } else if (orgReadRepository.listPostMemberUsernames(backup.targetId()).isEmpty()) {
                    addBlocking(vo, "APPROVER_INVALID",
                            "审批节点[" + node.name() + "]的备用审批人确定无人可审：岗位没有启用成员",
                            node.id(), null);
                }
            }
            case DEPT_LEADER, OLD_DEPT_LEADER, NEW_DEPT_LEADER -> {
                // 备用负责人按申请人/单据组织解析，具体无人由模拟运行暴露。
            }
        }
    }

    private void checkSelfApprovalWarning(ProcessDesignDefinition.Node node, PublishCheckVo vo) {
        ProcessDesignDefinition.SelfApproval selfApproval = node.selfApproval();
        if (selfApproval == null) {
            return;
        }
        if (SelfApprovalMode.of(selfApproval.mode()) == SelfApprovalMode.ALLOW) {
            addWarning(vo, "SELF_APPROVAL:" + node.id(),
                    "审批节点[" + node.name() + "]允许自审，存在申请人审批本人申请的风险",
                    node.id(), null);
        }
    }

    private void dryRunBpmn(ProcessTemplate version,
                            ProcessDesignDefinition.Definition definition,
                            List<ProcessDesignDefinition.Node> approvals,
                            PublishCheckVo vo) {
        String key = "visual_check_" + version.getId();
        try {
            byte[] zip = VisualBpmnGenerator.toZipBytes(key, definition);
            List<BpmnUserTasks.UserTaskRef> userTasks = BpmnUserTasks.parse(zip, key);
            List<ApproverSidecar.SidecarRule> sidecarRules = ApproverSidecar.visualRules(
                    approvals, userTasks, ProcessDesignDefinition.parallelMemberships(definition));
            byte[] synthesized = ApproverSidecar.synthesize(zip, key, sidecarRules);
            ConditionSidecar.synthesize(
                    synthesized, key, ProcessDesignDefinition.conditionRules(definition));
        } catch (IllegalArgumentException invalid) {
            addBlocking(vo, "BPMN_GENERATION", invalid.getMessage() + "，无法发布", null, null);
        } catch (IOException | RuntimeException failure) {
            addBlocking(vo, "BPMN_GENERATION", "可视化流程生成失败", null, null);
        }
    }

    // ------------------------------------------------------------------
    // 覆盖与模拟衍生警告
    // ------------------------------------------------------------------

    private PublishCheckCoverageVo emptyCoverage(ProcessDesignDefinition.Definition definition) {
        PublishCheckCoverageVo coverage = new PublishCheckCoverageVo();
        List<PublishCheckBranchVo> branches = new ArrayList<>();
        collectBranches(definition.nodes(), branches);
        coverage.setBranches(branches);
        coverage.setTotalBranches(branches.size());
        coverage.setCoveredBranches(0);
        coverage.setUncoveredBranches(branches.size());
        return coverage;
    }

    private static void collectBranches(List<ProcessDesignDefinition.DesignNode> nodes,
                                        List<PublishCheckBranchVo> out) {
        if (nodes == null) {
            return;
        }
        for (ProcessDesignDefinition.DesignNode node : nodes) {
            if (node instanceof ProcessDesignDefinition.ConditionNode condition) {
                for (ProcessDesignDefinition.Branch branch : condition.branches()) {
                    out.add(branchVo(condition, branch.id(),
                            DesignText.label(branch.name(), branch.id()), false));
                }
                if (condition.defaultBranch() != null) {
                    out.add(branchVo(condition, condition.defaultBranch().id(),
                            DesignText.label(condition.defaultBranch().name(), condition.defaultBranch().id()),
                            true));
                }
                for (ProcessDesignDefinition.Branch branch : condition.branches()) {
                    collectBranches(branch.nodes(), out);
                }
                if (condition.defaultBranch() != null) {
                    collectBranches(condition.defaultBranch().nodes(), out);
                }
            } else if (node instanceof ProcessDesignDefinition.ParallelNode parallel) {
                for (ProcessDesignDefinition.ParallelPath path : parallel.paths()) {
                    collectBranches(path.nodes(), out);
                }
            }
        }
    }

    private static PublishCheckBranchVo branchVo(ProcessDesignDefinition.ConditionNode condition,
                                                 String branchId, String branchName,
                                                 boolean defaultBranch) {
        PublishCheckBranchVo vo = new PublishCheckBranchVo();
        vo.setNodeId(condition.id());
        vo.setNodeName(condition.name());
        vo.setBranchId(branchId);
        vo.setBranchName(branchName);
        vo.setDefaultBranch(defaultBranch);
        vo.setCovered(false);
        return vo;
    }

    /** 用当前指纹下的成功模拟结果标记分支覆盖，并返回本次成功模拟的路径签名集合。 */
    private Set<String> applyCoverage(PublishCheckCoverageVo coverage,
                                      List<ProcessTemplateSimulation> successful) {
        Set<String> coveredKeys = new HashSet<>();
        Set<String> signatures = new LinkedHashSet<>();
        for (ProcessTemplateSimulation row : successful) {
            JsonNode result = parseResult(row);
            if (result == null) {
                continue;
            }
            List<String> signature = new ArrayList<>();
            for (JsonNode step : result.path("steps")) {
                if (!"CONDITION".equals(step.path("nodeType").asText())) {
                    continue;
                }
                String nodeId = step.path("nodeId").asText("");
                String branchId = step.path("selectedBranchId").asText("");
                if (StringUtils.hasText(nodeId) && StringUtils.hasText(branchId)) {
                    coveredKeys.add(branchKey(nodeId, branchId));
                    signature.add(nodeId + ":" + branchId);
                }
            }
            signatures.add(String.join(">", signature));
        }
        int covered = 0;
        for (PublishCheckBranchVo branch : coverage.getBranches()) {
            boolean hit = coveredKeys.contains(branchKey(branch.getNodeId(), branch.getBranchId()));
            branch.setCovered(hit);
            if (hit) {
                covered++;
            }
        }
        coverage.setTotalBranches(coverage.getBranches().size());
        coverage.setCoveredBranches(covered);
        coverage.setUncoveredBranches(coverage.getBranches().size() - covered);
        return signatures;
    }

    private List<String> fillPathCoverage(PublishCheckCoverageVo coverage,
                                          ProcessDesignDefinition.Definition definition,
                                          Set<String> simulationSignatures) {
        Set<String> paths = new LinkedHashSet<>();
        boolean complete = enumeratePaths(definition.nodes(), List.of(), paths);
        if (!complete) {
            coverage.setTotalPaths(null);
            coverage.setCoveredPaths(null);
            coverage.setUncoveredPaths(null);
            return List.of();
        }
        int covered = 0;
        List<String> uncovered = new ArrayList<>();
        for (String path : paths) {
            if (simulationSignatures.contains(path)) {
                covered++;
            } else {
                uncovered.add(path);
            }
        }
        coverage.setTotalPaths(paths.size());
        coverage.setCoveredPaths(covered);
        coverage.setUncoveredPaths(paths.size() - covered);
        return uncovered;
    }

    /**
     * 枚举全部结构路径签名（按遍历顺序拼接 {@code nodeId:branchId}，无分流为 ""）。
     * 并行节点各路径同时执行，按路径顺序连接各路径的条件组合；返回 false 表示超过枚举上限，
     * 调用方保守跳过路径覆盖统计。
     */
    private static boolean enumeratePaths(List<ProcessDesignDefinition.DesignNode> nodes,
                                          List<String> choices,
                                          Set<String> out) {
        List<List<String>> pathChoices = pathChoices(nodes);
        if (pathChoices == null) {
            return false;
        }
        for (List<String> choice : pathChoices) {
            if (out.size() >= MAX_PATH_ENUMERATION) {
                return false;
            }
            List<String> combined = new ArrayList<>(choices.size() + choice.size());
            combined.addAll(choices);
            combined.addAll(choice);
            out.add(String.join(">", combined));
        }
        return true;
    }

    /** 枚举一段节点的全部条件分支选择组合；超过上限返回 null。 */
    private static List<List<String>> pathChoices(List<ProcessDesignDefinition.DesignNode> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return List.of(List.of());
        }
        ProcessDesignDefinition.DesignNode first = nodes.get(0);
        List<ProcessDesignDefinition.DesignNode> rest = nodes.subList(1, nodes.size());
        List<List<String>> restChoices = pathChoices(rest);
        if (restChoices == null) {
            return null;
        }
        if (first instanceof ProcessDesignDefinition.Node) {
            return restChoices;
        }
        if (first instanceof ProcessDesignDefinition.ConditionNode condition) {
            List<List<String>> result = new ArrayList<>();
            for (ProcessDesignDefinition.Branch branch : condition.branches()) {
                List<List<String>> branchChoices = pathChoices(branch.nodes());
                if (branchChoices == null) {
                    return null;
                }
                if (!appendBranchChoices(result, condition.id() + ":" + branch.id(),
                        branchChoices, restChoices)) {
                    return null;
                }
            }
            if (condition.defaultBranch() != null) {
                List<List<String>> branchChoices = pathChoices(condition.defaultBranch().nodes());
                if (branchChoices == null) {
                    return null;
                }
                if (!appendBranchChoices(result, condition.id() + ":" + condition.defaultBranch().id(),
                        branchChoices, restChoices)) {
                    return null;
                }
            }
            return result;
        }
        ProcessDesignDefinition.ParallelNode parallel = (ProcessDesignDefinition.ParallelNode) first;
        List<List<String>> combined = List.of(List.of());
        for (ProcessDesignDefinition.ParallelPath path : parallel.paths()) {
            List<List<String>> pathChoices = pathChoices(path.nodes());
            if (pathChoices == null) {
                return null;
            }
            combined = cartesian(combined, pathChoices);
            if (combined == null) {
                return null;
            }
        }
        return cartesian(combined, restChoices);
    }

    private static boolean appendBranchChoices(List<List<String>> out, String branchKey,
                                               List<List<String>> branchChoices,
                                               List<List<String>> restChoices) {
        List<List<String>> combined = cartesian(branchChoices, restChoices);
        if (combined == null) {
            return false;
        }
        for (List<String> sequence : combined) {
            if (out.size() >= MAX_PATH_ENUMERATION) {
                return false;
            }
            List<String> line = new ArrayList<>(sequence.size() + 1);
            line.add(branchKey);
            line.addAll(sequence);
            out.add(line);
        }
        return true;
    }

    private static List<List<String>> cartesian(List<List<String>> left, List<List<String>> right) {
        if ((long) left.size() * right.size() > MAX_PATH_ENUMERATION) {
            return null;
        }
        List<List<String>> result = new ArrayList<>(left.size() * right.size());
        for (List<String> a : left) {
            for (List<String> b : right) {
                List<String> line = new ArrayList<>(a.size() + b.size());
                line.addAll(a);
                line.addAll(b);
                result.add(line);
            }
        }
        return result;
    }

    private void addCoverageWarnings(PublishCheckCoverageVo coverage,
                                     List<String> uncoveredPaths,
                                     PublishCheckVo vo) {
        for (PublishCheckBranchVo branch : coverage.getBranches()) {
            if (branch.isCovered()) {
                continue;
            }
            addWarning(vo,
                    "UNCOVERED_BRANCH:" + branch.getNodeId() + ":" + branch.getBranchId(),
                    "条件分支节点[" + DesignText.label(branch.getNodeName(), branch.getNodeId())
                            + "]的分支[" + branch.getBranchName() + "]尚未被成功模拟覆盖",
                    branch.getNodeId(), branch.getBranchId());
        }
        if (coverage.getUncoveredBranches() > 0 || uncoveredPaths == null
                || uncoveredPaths.isEmpty()) {
            return;
        }
        // 分支已全覆盖但组合路径仍有未覆盖：按路径给出警告，确认项按路径签名稳定标识。
        int emitted = 0;
        for (String path : uncoveredPaths) {
            if (emitted >= MAX_PATH_WARNINGS) {
                break;
            }
            if (path.isEmpty()) {
                continue;
            }
            addWarning(vo, "UNCOVERED_PATH:" + path,
                    "分支组合路径尚未被成功模拟覆盖：" + readablePath(path, coverage),
                    null, null);
            emitted++;
        }
    }

    private static String readablePath(String path, PublishCheckCoverageVo coverage) {
        List<String> parts = new ArrayList<>();
        for (String part : path.split(">")) {
            String[] pair = part.split(":", 2);
            if (pair.length != 2) {
                continue;
            }
            PublishCheckBranchVo branch = coverage.getBranches().stream()
                    .filter(item -> item.getNodeId().equals(pair[0])
                            && item.getBranchId().equals(pair[1]))
                    .findFirst().orElse(null);
            if (branch == null) {
                parts.add(part);
            } else {
                parts.add("条件分支节点[" + DesignText.label(branch.getNodeName(), branch.getNodeId())
                        + "]的分支[" + branch.getBranchName() + "]");
            }
        }
        return String.join(" → ", parts);
    }

    private void addSimulationWarnings(List<ProcessTemplateSimulation> successful,
                                       List<ProcessTemplateSimulation> allRuns,
                                       PublishCheckVo vo) {
        Set<String> seenConsecutive = new HashSet<>();
        Set<String> seenParallelSame = new HashSet<>();
        for (ProcessTemplateSimulation row : successful) {
            JsonNode result = parseResult(row);
            if (result == null) {
                continue;
            }
            for (JsonNode step : result.path("steps")) {
                if (step.path("sameApproverAcrossPaths").asBoolean(false)) {
                    String nodeId = step.path("nodeId").asText("");
                    String otherId = step.path("parallelWithNodeId").asText("");
                    if (StringUtils.hasText(nodeId) && StringUtils.hasText(otherId)) {
                        String pair = nodeId.compareTo(otherId) <= 0
                                ? nodeId + ":" + otherId : otherId + ":" + nodeId;
                        if (seenParallelSame.add(pair)) {
                            String nodeName = DesignText.label(step.path("nodeName").asText(""), nodeId);
                            String otherName = DesignText.label(
                                    step.path("parallelWithNodeName").asText(""), otherId);
                            addWarning(vo, "PARALLEL_SAME_APPROVER:" + pair,
                                    "并行路径同人多职责：节点[" + nodeName + "]与节点[" + otherName
                                            + "]预计由同一人分别处理",
                                    nodeId, null);
                        }
                    }
                }
                if (!step.path("consecutiveSameApprover").asBoolean(false)) {
                    continue;
                }
                String nodeId = step.path("nodeId").asText("");
                String previousId = step.path("consecutiveWithNodeId").asText("");
                if (!StringUtils.hasText(nodeId) || !StringUtils.hasText(previousId)) {
                    continue;
                }
                String key = "CONSECUTIVE_APPROVER:" + nodeId + ":" + previousId;
                if (!seenConsecutive.add(key)) {
                    continue;
                }
                String nodeName = DesignText.label(step.path("nodeName").asText(""), nodeId);
                String previousName = DesignText.label(step.path("consecutiveWithNodeName").asText(""), previousId);
                addWarning(vo, key,
                        "连续同人审批：节点[" + nodeName + "]与上一节点[" + previousName
                                + "]预计由同一人处理",
                        nodeId, null);
            }
        }
        String fingerprint = vo.getContentFingerprint();
        Set<String> seenNoApprover = new HashSet<>();
        for (ProcessTemplateSimulation row : allRuns) {
            if (row == null || row.getSuccess() == null || row.getSuccess() == 1) {
                continue;
            }
            if (!Objects.equals(fingerprint, row.getContentFingerprint())) {
                continue;
            }
            JsonNode result = parseResult(row);
            if (result == null) {
                continue;
            }
            String error = result.path("error").asText("");
            if (!error.contains("审批人无法解析")) {
                continue;
            }
            Long applicantId = row.getApplicantId();
            String nodeId = result.path("errorNodeId").asText("");
            String key = "SIMULATION_NO_APPROVER:" + applicantId + ":" + nodeId;
            if (!seenNoApprover.add(key)) {
                continue;
            }
            String applicantName = result.path("applicantName").asText("");
            if (!StringUtils.hasText(applicantName)) {
                applicantName = "申请人#" + applicantId;
            }
            String nodeName = DesignText.label(result.path("errorNodeName").asText(""), nodeId);
            addWarning(vo, key,
                    "模拟申请人[" + applicantName + "]在节点[" + nodeName + "]无人可审：" + error,
                    StringUtils.hasText(nodeId) ? nodeId : null, null);
        }
    }

    private void addRemovedFieldWarnings(ProcessTemplate version,
                                         ProcessTemplateDef def,
                                         ProcessDesignDefinition.Definition definition,
                                         PublishCheckVo vo) {
        if (def == null || def.getCurrentVersionId() == null
                || Objects.equals(def.getCurrentVersionId(), version.getId())) {
            return;
        }
        ProcessTemplate previous = templateRepository.getById(def.getCurrentVersionId());
        if (previous == null) {
            return;
        }
        Set<String> oldFields = formFieldKeys(previous.getFormProps());
        if (oldFields.isEmpty()) {
            return;
        }
        Set<String> newFields = formFieldKeys(version.getFormProps());
        Set<String> referenced = referencedConditionFields(definition);
        for (String field : oldFields) {
            if (newFields.contains(field) || referenced.contains(field)) {
                continue;
            }
            addWarning(vo, "REMOVED_FIELD:" + field,
                    "表单字段[" + field + "]已从上一版本移除且不再被条件引用，请确认兼容",
                    null, null);
        }
    }

    private static Set<String> referencedConditionFields(ProcessDesignDefinition.Definition definition) {
        Set<String> fields = new LinkedHashSet<>();
        if (definition == null) {
            return fields;
        }
        collectConditionFields(definition.nodes(), fields);
        return fields;
    }

    private static void collectConditionFields(List<ProcessDesignDefinition.DesignNode> nodes,
                                               Set<String> out) {
        if (nodes == null) {
            return;
        }
        for (ProcessDesignDefinition.DesignNode node : nodes) {
            if (node instanceof ProcessDesignDefinition.ConditionNode condition) {
                for (ProcessDesignDefinition.Branch branch : condition.branches()) {
                    for (ProcessDesignDefinition.ConditionGroup group : branch.groups()) {
                        for (ProcessDesignDefinition.Condition rule : group.conditions()) {
                            if (StringUtils.hasText(rule.field())) {
                                out.add(rule.field());
                            }
                        }
                    }
                    collectConditionFields(branch.nodes(), out);
                }
                if (condition.defaultBranch() != null) {
                    collectConditionFields(condition.defaultBranch().nodes(), out);
                }
            } else if (node instanceof ProcessDesignDefinition.ParallelNode parallel) {
                for (ProcessDesignDefinition.ParallelPath path : parallel.paths()) {
                    collectConditionFields(path.nodes(), out);
                }
            }
        }
    }

    /** 从 form-create 规则提取全部字段标识（含嵌套 children，不限于条件可用控件）。 */
    private static Set<String> formFieldKeys(String formProps) {
        Set<String> keys = new LinkedHashSet<>();
        for (FormFieldExtractor.RawField field : FormFieldExtractor.extract(formProps)) {
            keys.add(field.field());
        }
        return keys;
    }

    // ------------------------------------------------------------------
    // 上传版本独立校验
    // ------------------------------------------------------------------

    private void checkUpload(ProcessTemplate version, PublishCheckVo vo) {
        vo.setSimulationValid(true);
        String path = version.getProcessDefinitionPath();
        String key = version.getProcessDefinitionKey();
        if (!StringUtils.hasText(path) || !StringUtils.hasText(key)) {
            addBlocking(vo, "UPLOAD_INVALID", "流程 zip 无法让发起成立", null, null);
            return;
        }
        String sha256;
        try {
            sha256 = processDefinitionStorage.sha256(path);
        } catch (IOException missing) {
            addBlocking(vo, "UPLOAD_INVALID", "流程 zip 不存在或无法读取", null, null);
            return;
        } catch (IllegalArgumentException invalidPath) {
            addBlocking(vo, "UPLOAD_INVALID", "流程 zip 路径无效", null, null);
            return;
        }
        if (!processDefinitionStorage.isContentAddressedPath(path, sha256)) {
            addBlocking(vo, "UPLOAD_INVALID",
                    "流程 zip 路径必须由内容摘要确定，请重新上传流程 zip", null, null);
            return;
        }
        byte[] zip;
        try (InputStream content = processDefinitionStorage.open(path)) {
            if (content == null) {
                addBlocking(vo, "UPLOAD_INVALID", "流程 zip 不存在或无法读取", null, null);
                return;
            }
            zip = content.readAllBytes();
        } catch (IOException missing) {
            addBlocking(vo, "UPLOAD_INVALID", "流程 zip 不存在或无法读取", null, null);
            return;
        } catch (IllegalArgumentException invalidPath) {
            addBlocking(vo, "UPLOAD_INVALID", "流程 zip 路径无效", null, null);
            return;
        }
        List<BpmnUserTasks.UserTaskRef> userTasks;
        try {
            userTasks = BpmnUserTasks.parse(zip, key);
        } catch (IllegalArgumentException unparsable) {
            addBlocking(vo, "UPLOAD_BPMN", unparsable.getMessage() + "，无法发布", null, null);
            return;
        }
        List<ProcessApproverRule> rules = approverRuleService.findRules(version.getId());
        try {
            approverRuleService.validateForPublish(userTasks, rules);
        } catch (BusinessException invalid) {
            addBlocking(vo, "APPROVER_INVALID", invalid.getMessage(), null, null);
        }
        PublishCheckStatsVo stats = new PublishCheckStatsVo();
        stats.setNodeCount(userTasks.size());
        stats.setLongestPath(userTasks.size());
        stats.setBranchCount(0);
        vo.setStats(stats);
        addInfo(vo, "SUMMARY", summaryMessage(stats), null, null);
    }

    // ------------------------------------------------------------------
    // 公共辅助
    // ------------------------------------------------------------------

    private String resolveBusinessType(ProcessTemplate version, ProcessTemplateDef def) {
        return ApprovalTemplateSupport.resolveBusinessType(
                version, def, businessTemplateRepository.listAll());
    }

    private static PublishCheckStatsVo statsOf(ProcessDesignDefinition.Definition definition) {
        List<ProcessDesignDefinition.Node> approvals =
                ProcessDesignDefinition.approvalNodes(definition.nodes());
        PublishCheckStatsVo stats = new PublishCheckStatsVo();
        stats.setNodeCount(approvals.size());
        stats.setLongestPath(pathApprovalCount(definition.nodes()));
        stats.setBranchCount(countBranches(definition.nodes()));
        return stats;
    }

    private static int countBranches(List<ProcessDesignDefinition.DesignNode> nodes) {
        int count = 0;
        if (nodes == null) {
            return 0;
        }
        for (ProcessDesignDefinition.DesignNode node : nodes) {
            if (node instanceof ProcessDesignDefinition.ConditionNode condition) {
                count += condition.branches().size();
                for (ProcessDesignDefinition.Branch branch : condition.branches()) {
                    count += countBranches(branch.nodes());
                }
                if (condition.defaultBranch() != null) {
                    count += countBranches(condition.defaultBranch().nodes());
                }
            } else if (node instanceof ProcessDesignDefinition.ParallelNode parallel) {
                for (ProcessDesignDefinition.ParallelPath path : parallel.paths()) {
                    count += countBranches(path.nodes());
                }
            }
        }
        return count;
    }

    /** 最长审批路径（审批节点数，与前端 designSummary 同口径）：并行路径取最长一条。 */
    private static int pathApprovalCount(List<ProcessDesignDefinition.DesignNode> nodes) {
        int approvals = 0;
        for (int index = 0; index < nodes.size(); index++) {
            ProcessDesignDefinition.DesignNode node = nodes.get(index);
            if (node instanceof ProcessDesignDefinition.Node) {
                approvals++;
                continue;
            }
            int tail = pathApprovalCount(nodes.subList(index + 1, nodes.size()));
            int branchMax = 0;
            if (node instanceof ProcessDesignDefinition.ConditionNode condition) {
                for (ProcessDesignDefinition.Branch branch : condition.branches()) {
                    branchMax = Math.max(branchMax, pathApprovalCount(branch.nodes()));
                }
                if (condition.defaultBranch() != null) {
                    branchMax = Math.max(branchMax,
                            pathApprovalCount(condition.defaultBranch().nodes()));
                }
            } else if (node instanceof ProcessDesignDefinition.ParallelNode parallel) {
                for (ProcessDesignDefinition.ParallelPath path : parallel.paths()) {
                    branchMax = Math.max(branchMax, pathApprovalCount(path.nodes()));
                }
            }
            return approvals + branchMax + tail;
        }
        return approvals;
    }

    private static String summaryMessage(PublishCheckStatsVo stats) {
        return "共 " + stats.getNodeCount() + " 个审批节点，最长审批路径 "
                + stats.getLongestPath() + " 步，分支 " + stats.getBranchCount() + " 个";
    }

    private static void addBlocking(PublishCheckVo vo, String code, String message,
                                    String nodeId, String branchId) {
        if (!StringUtils.hasText(message)) {
            return;
        }
        for (PublishCheckIssueVo existing : vo.getBlocking()) {
            if (Objects.equals(existing.getMessage(), message)) {
                if (existing.getNodeId() == null && nodeId != null) {
                    existing.setNodeId(nodeId);
                }
                if (existing.getBranchId() == null && branchId != null) {
                    existing.setBranchId(branchId);
                }
                return;
            }
        }
        PublishCheckIssueVo issue = new PublishCheckIssueVo();
        issue.setLevel(LEVEL_BLOCKING);
        issue.setCode(code);
        issue.setMessage(message);
        issue.setNodeId(nodeId);
        issue.setBranchId(branchId);
        vo.getBlocking().add(issue);
    }

    private static void addWarning(PublishCheckVo vo, String code, String message,
                                   String nodeId, String branchId) {
        if (!StringUtils.hasText(message)) {
            return;
        }
        for (PublishCheckIssueVo existing : vo.getWarnings()) {
            if (Objects.equals(existing.getCode(), code)) {
                return;
            }
        }
        PublishCheckIssueVo issue = new PublishCheckIssueVo();
        issue.setLevel(LEVEL_WARNING);
        issue.setCode(code);
        issue.setMessage(message);
        issue.setNodeId(nodeId);
        issue.setBranchId(branchId);
        vo.getWarnings().add(issue);
    }

    private static void addInfo(PublishCheckVo vo, String code, String message,
                                String nodeId, String branchId) {
        PublishCheckIssueVo issue = new PublishCheckIssueVo();
        issue.setLevel(LEVEL_INFO);
        issue.setCode(code);
        issue.setMessage(message);
        issue.setNodeId(nodeId);
        issue.setBranchId(branchId);
        vo.getInfos().add(issue);
    }

    private static String branchKey(String nodeId, String branchId) {
        return nodeId + "\u0000" + branchId;
    }

    private static JsonNode parseResult(ProcessTemplateSimulation row) {
        if (row == null || !StringUtils.hasText(row.getResult())) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(row.getResult());
            return node == null || !node.isObject() ? null : node;
        } catch (Exception unparsable) {
            return null;
        }
    }

    private static Set<String> normalizeCodes(List<String> raw) {
        Set<String> codes = new LinkedHashSet<>();
        if (raw == null) {
            return codes;
        }
        for (String code : raw) {
            if (StringUtils.hasText(code)) {
                codes.add(code.trim());
            }
        }
        return codes;
    }

    private static String warningFingerprint(List<PublishCheckIssueVo> warnings) {
        List<String> codes = warnings == null ? List.of()
                : warnings.stream()
                .map(PublishCheckIssueVo::getCode)
                .filter(StringUtils::hasText)
                .distinct()
                .sorted()
                .toList();
        return ContentDigest.sha256Hex(String.join("\n", codes));
    }

    /** 供后续发布记录与扩展使用的已确认警告序列化（JSON 数组字符串）。 */
    public static String confirmedWarningsJson(List<String> confirmedWarnings) {
        Set<String> codes = normalizeCodes(confirmedWarnings);
        try {
            return MAPPER.writeValueAsString(new ArrayList<>(codes));
        } catch (RuntimeException e) {
            return "[]";
        }
    }
}
