package com.lautung.lingshu.oa.process.simulation;

import com.lautung.lingshu.oa.common.validation.ValidationMessages;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.model.process.ProcessTemplateSimulation;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.ProcessStartSupport;
import com.lautung.lingshu.oa.process.approval.ApprovalMode;
import com.lautung.lingshu.oa.process.approval.ApproverResolver;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionDecisionEngine;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldCatalog;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshotService;
import com.lautung.lingshu.oa.process.design.condition.FormFieldExtractor;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar.SidecarRule;
import com.lautung.lingshu.oa.process.repository.OaBusinessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateDefRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateSimulationRepository;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.process.SimulationApplicantVo;
import com.lautung.lingshu.oa.vo.process.SimulationApproverVo;
import com.lautung.lingshu.oa.vo.process.SimulationBranchVo;
import com.lautung.lingshu.oa.vo.process.SimulationFieldVo;
import com.lautung.lingshu.oa.vo.process.SimulationRunVo;
import com.lautung.lingshu.oa.vo.process.SimulationStepVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 审批模板只读模拟运行（#581，ADR 0094/0095）：按已保存的可视化版本与手填测试数据遍历
 * 设计定义，复用服务端 {@link ConditionDecisionEngine} 与 {@link ApproverResolver}（同一优先级、
 * 组内且组间或、当前组织解析与自审策略），只读不产生任何真实审批、待办、通知、历史或业务回写。
 *
 * <p>测试数据只从请求手填值读取（申请人与部门等系统字段按选定申请人从组织数据推导），
 * 不调用业务条件字段提供方、不读真实报销单等业务记录。每次运行（成功与失败）都保存记录与
 * 内容指纹，供 #582 判定有效成功模拟与变更后失效。
 *
 * <p>申请人选项与预计审批人展示受操作者数据范围限制：范围外的审批人不返回身份信息。
 */
@Service
public class ProcessTemplateSimulationService {

    private static final String NODE_TYPE_APPROVAL = ProcessDesignDefinition.NODE_TYPE_APPROVAL;
    private static final String NODE_TYPE_CONDITION = ProcessDesignDefinition.NODE_TYPE_CONDITION;
    private static final String NODE_TYPE_PARALLEL = ProcessDesignDefinition.NODE_TYPE_PARALLEL;
    private static final String PHASE_START = "START";
    private static final String PHASE_MIDWAY = "MIDWAY";
    private static final int APPLICANT_LIMIT = 100;
    private static final int ERROR_MESSAGE_LIMIT = 500;
    /** 测试数据/结果序列化 UTF-8 字节上限：与快照、条件判断记录同口径（1 MiB）。 */
    private static final int MAX_PERSISTED_JSON_BYTES = 1_048_576;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OaProcessTemplateRepository templateRepository;
    private final OaProcessTemplateDefRepository templateDefRepository;
    private final OaBusinessTemplateRepository businessTemplateRepository;
    private final ProcessOrgReadRepository orgReadRepository;
    private final ApproverResolver approverResolver;
    private final ConditionSnapshotService conditionSnapshotService;
    private final OaProcessTemplateSimulationRepository simulationRepository;
    private final DataScopeProvider dataScopeProvider;

    public ProcessTemplateSimulationService(
            OaProcessTemplateRepository templateRepository,
            OaProcessTemplateDefRepository templateDefRepository,
            OaBusinessTemplateRepository businessTemplateRepository,
            ProcessOrgReadRepository orgReadRepository,
            ApproverResolver approverResolver,
            ConditionSnapshotService conditionSnapshotService,
            OaProcessTemplateSimulationRepository simulationRepository,
            DataScopeProvider dataScopeProvider) {
        this.templateRepository = templateRepository;
        this.templateDefRepository = templateDefRepository;
        this.businessTemplateRepository = businessTemplateRepository;
        this.orgReadRepository = orgReadRepository;
        this.approverResolver = approverResolver;
        this.conditionSnapshotService = conditionSnapshotService;
        this.simulationRepository = simulationRepository;
        this.dataScopeProvider = dataScopeProvider;
    }

    /** 操作者授权范围内可选的模拟申请人（启用未删用户，按数据范围过滤）。 */
    public List<SimulationApplicantVo> listApplicants(Long operatorId, String keyword) {
        DataScope scope = dataScopeProvider.resolve(operatorId);
        String normalized = StringUtils.hasText(keyword) ? keyword.trim() : null;
        List<SysUser> users = orgReadRepository.listEnabledUsersInScope(scope, normalized, APPLICANT_LIMIT);
        List<SimulationApplicantVo> result = new ArrayList<>(users.size());
        for (SysUser user : users) {
            result.add(toApplicantVo(user));
        }
        return result;
    }

    /**
     * 执行一次只读模拟并持久化结果。请求级错误（版本不存在/非可视化来源/申请人越权）抛 201；
     * 运行期问题（条件取值异常、审批人无法解析、无人可审）记录为失败结果并定位节点。
     */
    @Transactional(rollbackFor = Exception.class)
    public SimulationRunVo simulate(Long versionId, Long applicantId,
                                    Map<String, Object> rawTestData, Long operatorId) {
        return simulateInternal(versionId, applicantId, rawTestData, operatorId, false);
    }

    /**
     * 模拟场景专用入口（评审 5107757286）：请求级输入错误（必填缺失、测试字段不在条件字段目录、
     * 测试数据格式无效）保留 {@link BusinessException}(201) 向上抛，由场景保存整体回滚、批量重跑
     * 只记该项失败且不更新基准；运行期失败（无人可审、条件取值异常）仍落 {@code success=false} 结果。
     * 直接模拟接口继续走 {@link #simulate} 的既有 {@code success=false} 契约。
     */
    @Transactional(rollbackFor = Exception.class)
    public SimulationRunVo simulateForScenario(Long versionId, Long applicantId,
                                               Map<String, Object> rawTestData, Long operatorId) {
        return simulateInternal(versionId, applicantId, rawTestData, operatorId, true);
    }

    private SimulationRunVo simulateInternal(Long versionId, Long applicantId,
                                             Map<String, Object> rawTestData, Long operatorId,
                                             boolean propagateRequestErrors) {
        ProcessTemplate version = versionId == null ? null : templateRepository.getById(versionId);
        if (version == null) {
            throw new BusinessException(201, "审批模板版本不存在");
        }
        if (!ApprovalTemplateSupport.来源_可视化.equals(version.getProcessSource())) {
            throw new BusinessException(201, "流程 zip 模板不提供模拟运行");
        }
        if (applicantId == null) {
            throw new BusinessException(201, "申请人不能为空");
        }
        ProcessTemplateDef def = version.getTemplateId() == null
                ? null : templateDefRepository.getById(version.getTemplateId());
        DataScope scope = dataScopeProvider.resolve(operatorId);
        SysUser applicant = requireScopedApplicant(applicantId, scope);
        ProcessDesignDefinition.Definition definition;
        try {
            definition = ProcessDesignDefinition.parseForSaveModel(version.getDesignDefinition());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(201, e.getMessage());
        }
        String businessType = resolveBusinessType(version, def);
        List<ConditionFieldDefinition> catalog =
                conditionSnapshotService.catalogFor(version, businessType);
        Map<String, Object> testData = rawTestData == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(rawTestData);

        SimulationRunVo result = new SimulationRunVo();
        result.setTemplateVersionId(version.getId());
        result.setTemplateId(version.getTemplateId());
        result.setContentFingerprint(SimulationFingerprint.compute(version, def, businessType));
        result.setApplicantId(applicant.getId());
        result.setApplicantName(applicant.getName());
        result.setApplicantDeptId(applicant.getDeptId());
        result.setApplicantDeptName(applicant.getDeptName());
        result.setSteps(new ArrayList<>());
        result.setWarnings(new ArrayList<>());
        result.setFields(new ArrayList<>());

        TraversalContext context = new TraversalContext(result, scope, applicant, definition, catalog);
        if (propagateRequestErrors) {
            prepareTraversal(version, def, catalog, applicant, testData, result, context);
        } else {
            try {
                prepareTraversal(version, def, catalog, applicant, testData, result, context);
            } catch (BusinessException requestFailure) {
                recordRunFailure(result, requestFailure);
                persist(result, testData, operatorId);
                return result;
            }
        }
        try {
            traverse(definition.nodes(), context);
            result.setSuccess(true);
        } catch (BusinessException failure) {
            recordRunFailure(result, failure);
        } catch (TraversalStopped ignored) {
            result.setSuccess(false);
        }
        persist(result, testData, operatorId);
        return result;
    }

    /** 请求级输入校验与条件快照构建：场景入口让 201 向上抛，直接模拟入口捕获为失败结果。 */
    private void prepareTraversal(ProcessTemplate version,
                                         ProcessTemplateDef def,
                                         List<ConditionFieldDefinition> catalog,
                                         SysUser applicant,
                                         Map<String, Object> testData,
                                         SimulationRunVo result,
                                         TraversalContext context) {
        if (!ApprovalTemplateSupport.isBusinessPurpose(def == null ? null : def.getPurpose())) {
            requireRequiredFields(version.getFormProps(), catalog, applicant, testData);
        }
        ConditionSnapshot snapshot =
                buildSnapshot(version.getFormProps(), catalog, applicant, testData);
        result.setFields(fieldViews(catalog, snapshot));
        context.snapshot = snapshot;
    }

    private static void recordRunFailure(SimulationRunVo result, BusinessException failure) {
        if (!StringUtils.hasText(result.getError())) {
            result.setError(messageOf(failure));
            result.setErrorPhase(PHASE_START);
        }
        result.setSuccess(false);
    }

    /**
     * 发布前证据核对（#582 复用）：该版本是否存在内容指纹与当前已保存内容一致的最近成功模拟。
     * 修改流程、条件、审批人或相关字段后指纹变化，旧结果不再有效。
     */
    public boolean hasCurrentSuccessfulSimulation(Long versionId) {
        ProcessTemplate version = versionId == null ? null : templateRepository.getById(versionId);
        if (version == null) {
            return false;
        }
        ProcessTemplateDef def = version.getTemplateId() == null
                ? null : templateDefRepository.getById(version.getTemplateId());
        String fingerprint = SimulationFingerprint.compute(version, def, resolveBusinessType(version, def));
        return simulationRepository.existsSuccessfulWithFingerprint(versionId, fingerprint);
    }

    /** 该版本最近一次模拟运行（不论成败）；不存在返回空。 */
    public Optional<ProcessTemplateSimulation> latestRun(Long versionId) {
        return simulationRepository.findLatestByTemplateVersionId(versionId);
    }

    private SysUser requireScopedApplicant(Long applicantId, DataScope scope) {
        SysUser applicant = orgReadRepository.findSimulationApplicantById(applicantId)
                .orElseThrow(() -> new BusinessException(201, "申请人不存在或已停用"));
        if (applicant.getStatus() == null || applicant.getStatus() != 1) {
            throw new BusinessException(201, "申请人不存在或已停用");
        }
        if (!withinScope(applicant, scope)) {
            throw new BusinessException(201, "无权选择该申请人");
        }
        return applicant;
    }

    /** 申请人/审批人是否落在操作者数据范围内（模拟与模拟场景共用同一口径）。 */
    static boolean withinScope(SysUser user, DataScope scope) {
        if (scope == null) {
            return false;
        }
        if (scope.isUnrestricted()) {
            return true;
        }
        if (scope.getSelfUserId() != null && scope.getSelfUserId().equals(user.getId())) {
            return true;
        }
        return user.getDeptId() != null && scope.getDeptIds().contains(user.getDeptId());
    }

    /** 业务类型解析与模板发布条件目录同一口径（唯一 owner 在 ApprovalTemplateSupport）。 */
    private String resolveBusinessType(ProcessTemplate version, ProcessTemplateDef def) {
        return ApprovalTemplateSupport.resolveBusinessType(
                version, def, businessTemplateRepository.listAll());
    }

    /**
     * 模拟必填校验只覆盖条件字段目录中的字段与系统字段（review #587）：非条件表单控件
     * （如必填日期区间、附件）不在模拟手填范围内，不得阻塞模拟与发布；系统字段按选定申请人推导。
     */
    private static void requireRequiredFields(String formProps,
                                              List<ConditionFieldDefinition> catalog,
                                              SysUser applicant,
                                              Map<String, Object> testData) {
        Set<String> scope = new HashSet<>();
        for (ConditionFieldDefinition definition : catalog) {
            scope.add(definition.field());
        }
        scope.add(ConditionSnapshot.APPLICANT_ID_FIELD);
        scope.add(ConditionSnapshot.APPLICANT_DEPT_ID_FIELD);
        Map<String, Object> checkData = new LinkedHashMap<>(testData);
        checkData.put(ConditionSnapshot.APPLICANT_ID_FIELD, String.valueOf(applicant.getId()));
        checkData.put(ConditionSnapshot.APPLICANT_DEPT_ID_FIELD,
                applicant.getDeptId() == null ? null : String.valueOf(applicant.getDeptId()));
        String formValues;
        try {
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("formData", checkData);
            formValues = MAPPER.writeValueAsString(root);
        } catch (RuntimeException e) {
            throw new BusinessException(201, "测试数据格式无效");
        }
        List<String> messages = ProcessStartSupport.missingRequiredMessages(formProps, formValues, scope);
        if (!messages.isEmpty()) {
            throw new BusinessException(201, ValidationMessages.join(messages));
        }
    }

    /**
     * 构建与真实发起同形的条件字段快照：申请人与申请部门按选定申请人从组织数据推导，
     * 其余字段（含业务字段如报销合计）只取手填测试数据，绝不调用业务提供方读真实单据。
     * 完整表单测试数据里的非条件字段（如日期区间）可作为测试数据接受，但不进入条件快照。
     */
    private ConditionSnapshot buildSnapshot(String formProps,
                                            List<ConditionFieldDefinition> catalog,
                                            SysUser applicant,
                                            Map<String, Object> testData) {
        Set<String> knownFormFields = formFieldKeys(formProps);
        for (String key : testData.keySet()) {
            if (ConditionSnapshot.isSystemField(key)) {
                continue;
            }
            if (ConditionFieldCatalog.find(catalog, key) != null) {
                continue;
            }
            if (knownFormFields.contains(key)) {
                continue;
            }
            throw new BusinessException(201, "测试字段[" + key + "]不在条件字段目录中");
        }
        Map<String, ConditionSnapshot.Field> fields = new LinkedHashMap<>();
        for (ConditionFieldDefinition definition : catalog) {
            if (ConditionSnapshot.isSystemField(definition.field())) {
                continue;
            }
            Object value = ConditionSnapshotService.normalizeValue(
                    definition, testData.get(definition.field()));
            fields.put(definition.field(), new ConditionSnapshot.Field(
                    definition.field(), definition.displayName(), definition.type(), value));
        }
        fields.put(ConditionSnapshot.APPLICANT_ID_FIELD, new ConditionSnapshot.Field(
                ConditionSnapshot.APPLICANT_ID_FIELD, "申请人", ConditionFieldType.USER,
                String.valueOf(applicant.getId())));
        fields.put(ConditionSnapshot.APPLICANT_DEPT_ID_FIELD, new ConditionSnapshot.Field(
                ConditionSnapshot.APPLICANT_DEPT_ID_FIELD, "申请部门", ConditionFieldType.DEPT,
                applicant.getDeptId() == null ? null : String.valueOf(applicant.getDeptId())));
        return new ConditionSnapshot(fields);
    }

    private static Set<String> formFieldKeys(String formProps) {
        Set<String> keys = new HashSet<>();
        for (FormFieldExtractor.RawField field : FormFieldExtractor.extract(formProps)) {
            keys.add(field.field());
        }
        return keys;
    }

    private static List<SimulationFieldVo> fieldViews(List<ConditionFieldDefinition> catalog,
                                                      ConditionSnapshot snapshot) {
        List<SimulationFieldVo> views = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ConditionFieldDefinition definition : catalog) {
            snapshot.field(definition.field()).ifPresent(field -> {
                views.add(toFieldVo(field));
                seen.add(definition.field());
            });
        }
        for (String systemField : List.of(
                ConditionSnapshot.APPLICANT_ID_FIELD, ConditionSnapshot.APPLICANT_DEPT_ID_FIELD)) {
            if (seen.contains(systemField)) {
                continue;
            }
            snapshot.field(systemField).ifPresent(field -> views.add(toFieldVo(field)));
        }
        return views;
    }

    private static SimulationFieldVo toFieldVo(ConditionSnapshot.Field field) {
        SimulationFieldVo vo = new SimulationFieldVo();
        vo.setField(field.field());
        vo.setLabel(field.displayName());
        vo.setType(field.type() == null ? null : field.type().name());
        vo.setValue(field.value());
        return vo;
    }

    private void traverse(List<ProcessDesignDefinition.DesignNode> nodes, TraversalContext context) {
        if (nodes == null) {
            return;
        }
        for (ProcessDesignDefinition.DesignNode node : nodes) {
            if (node instanceof ProcessDesignDefinition.Node approval) {
                visitApproval(approval, context);
            } else if (node instanceof ProcessDesignDefinition.ConditionNode condition) {
                visitCondition(condition, context);
            } else if (node instanceof ProcessDesignDefinition.ParallelNode parallel) {
                visitParallel(parallel, context);
            }
        }
    }

    /**
     * 并行节点（#600）：按路径顺序遍历全部路径（各路径同时启动），路径内支持顺序、条件、
     * 或签与会签。同一人在不同路径承担职责时提示；任一启动所需节点无人可审时整次模拟失败
     * 并定位到具体节点。
     */
    private void visitParallel(ProcessDesignDefinition.ParallelNode node, TraversalContext context) {
        SimulationStepVo step = new SimulationStepVo();
        step.setNodeId(node.id());
        step.setNodeType(NODE_TYPE_PARALLEL);
        step.setNodeName(node.name());
        context.result.getSteps().add(step);

        boolean incomingStart = context.startPhase;
        List<String> incomingPrevious = context.previousApprovers;
        String incomingPrevId = context.previousApprovalNodeId;
        String incomingPrevName = context.previousApprovalNodeName;
        List<List<PathApprovalRef>> pathRefs = new ArrayList<>();
        List<String> unionApprovers = new ArrayList<>();
        Set<String> unionSeen = new HashSet<>();
        boolean anyApproval = false;
        for (ProcessDesignDefinition.ParallelPath path : node.paths()) {
            context.currentParallel = new ProcessDesignDefinition.ParallelMembership(
                    node.id(), node.name(), path.id(), path.name());
            context.startPhase = incomingStart;
            context.previousApprovers = incomingPrevious;
            context.previousApprovalNodeId = incomingPrevId;
            context.previousApprovalNodeName = incomingPrevName;
            context.pathApprovalRefs = new ArrayList<>();
            traverse(path.nodes(), context);
            List<PathApprovalRef> refs = context.pathApprovalRefs;
            context.pathApprovalRefs = null;
            pathRefs.add(refs);
            if (!refs.isEmpty()) {
                anyApproval = true;
            }
            for (PathApprovalRef ref : refs) {
                for (String username : ref.usernames()) {
                    if (unionSeen.add(username)) {
                        unionApprovers.add(username);
                    }
                }
            }
        }
        context.currentParallel = null;
        context.startPhase = incomingStart && !anyApproval;
        context.previousApprovers = unionApprovers;
        context.previousApprovalNodeId = node.id();
        context.previousApprovalNodeName = node.name();
        warnParallelSameApprover(pathRefs, context);
    }

    private void warnParallelSameApprover(List<List<PathApprovalRef>> pathRefs,
                                          TraversalContext context) {
        for (int firstPath = 0; firstPath < pathRefs.size(); firstPath++) {
            for (int secondPath = firstPath + 1; secondPath < pathRefs.size(); secondPath++) {
                for (PathApprovalRef first : pathRefs.get(firstPath)) {
                    for (PathApprovalRef second : pathRefs.get(secondPath)) {
                        List<String> common = new ArrayList<>();
                        for (String username : first.usernames()) {
                            if (second.usernames().contains(username) && !common.contains(username)) {
                                common.add(username);
                            }
                        }
                        if (common.isEmpty()) {
                            continue;
                        }
                        markParallelSame(first.step(), second.nodeId(), second.nodeName());
                        markParallelSame(second.step(), first.nodeId(), first.nodeName());
                        String key = first.nodeId() + ":" + second.nodeId() + ":"
                                + String.join(",", common);
                        if (context.parallelWarningKeys.add(key)) {
                            context.result.getWarnings().add(
                                    parallelWarning(second, first, common, context));
                        }
                    }
                }
            }
        }
    }

    private static void markParallelSame(SimulationStepVo step, String otherNodeId,
                                         String otherNodeName) {
        step.setSameApproverAcrossPaths(true);
        if (!StringUtils.hasText(step.getParallelWithNodeId())) {
            step.setParallelWithNodeId(otherNodeId);
            step.setParallelWithNodeName(otherNodeName);
        }
    }

    private String parallelWarning(PathApprovalRef later,
                                   PathApprovalRef earlier,
                                   List<String> commonUsernames,
                                   TraversalContext context) {
        List<String> visibleNames = new ArrayList<>();
        for (String username : commonUsernames) {
            SysUser summary = context.approverSummaries.get(username);
            if (summary != null && withinScope(summary, context.scope)) {
                visibleNames.add(StringUtils.hasText(summary.getName())
                        ? summary.getName() : summary.getUsername());
            }
        }
        String subject = visibleNames.isEmpty() ? "预计由同一人分别处理"
                : "预计由同一人（" + String.join("、", visibleNames) + "）分别处理";
        return "并行路径同人多职责：节点[" + later.nodeName() + "]与节点["
                + earlier.nodeName() + "]" + subject;
    }

    private static void applyParallelMembership(SimulationStepVo step, TraversalContext context) {
        ProcessDesignDefinition.ParallelMembership membership = context.currentParallel;
        if (membership == null) {
            return;
        }
        step.setParallelNodeId(membership.parallelNodeId());
        step.setParallelNodeName(membership.parallelNodeName());
        step.setParallelPathId(membership.pathId());
        step.setParallelPathName(membership.pathName());
    }

    private void visitApproval(ProcessDesignDefinition.Node node, TraversalContext context) {
        SimulationStepVo step = new SimulationStepVo();
        step.setNodeId(node.id());
        step.setNodeType(NODE_TYPE_APPROVAL);
        step.setNodeName(node.name());
        applyParallelMembership(step, context);
        context.result.getSteps().add(step);

        try {
            ProcessDesignDefinition.validateApprover(node);
        } catch (IllegalArgumentException invalid) {
            failNode(context, step, node, invalid.getMessage());
            throw TraversalStopped.INSTANCE;
        }

        boolean inParallel = context.currentParallel != null;
        ProcessDesignDefinition.Approver backup = node.hasBackupApprover()
                ? node.backupApprover() : null;
        SidecarRule rule = SidecarRule.builder(
                        node.id(),
                        node.approver().sourceType(),
                        node.approver().targetId(),
                        context.orderOf(node.id()))
                .selfApproval(node.selfApproval().mode(), node.selfApproval().transferUser())
                .approvalMode(ApproverSidecar.freezeApprovalMode(node.approvalMode()))
                .nodeName(inParallel ? node.name() : null)
                .backupApprover(
                        backup == null ? null : backup.sourceType(),
                        backup == null ? null : backup.targetId())
                .timeLimitHours(node.timeLimitHours())
                .build();
        step.setApproverSourceType(rule.sourceType());
        step.setApprovalMode(node.approvalMode());
        step.setTimeLimitHours(node.timeLimitHours());
        ApproverResolver.ResolvedApprovers resolved;
        try {
            resolved = approverResolver.resolve(rule, context.applicant.getUsername(), context.snapshot);
        } catch (BusinessException failure) {
            failNode(context, step, node, messageOf(failure));
            throw TraversalStopped.INSTANCE;
        }
        boolean countersign = ApprovalMode.COUNTERSIGN.name().equals(node.approvalMode());
        step.setCandidate(!countersign && resolved.candidate());
        if (resolved.backupUsed()) {
            step.setBackupApproverUsed(true);
            step.setBackupReason(resolved.backupReason());
        }
        context.ensureSummaries(resolved.usernames());
        step.setApprovers(representApprovers(resolved.usernames(), context));
        if (inParallel) {
            context.pathApprovalRefs.add(new PathApprovalRef(
                    step, node.id(), node.name(), resolved.usernames()));
        }
        context.startPhase = false;

        List<String> currentApprovers = resolved.usernames();
        if (context.previousApprovers != null && !context.previousApprovers.isEmpty()
                && !currentApprovers.isEmpty()) {
            List<String> common = new ArrayList<>();
            for (String username : currentApprovers) {
                if (context.previousApprovers.contains(username)) {
                    common.add(username);
                }
            }
            if (!common.isEmpty()) {
                step.setConsecutiveSameApprover(true);
                step.setConsecutiveWithNodeId(context.previousApprovalNodeId);
                step.setConsecutiveWithNodeName(context.previousApprovalNodeName);
                context.result.getWarnings().add(consecutiveWarning(
                        node, context.previousApprovalNodeName, common, context));
            }
        }
        context.previousApprovers = currentApprovers;
        context.previousApprovalNodeId = node.id();
        context.previousApprovalNodeName = node.name();
        context.approvalSteps++;
    }

    private String consecutiveWarning(ProcessDesignDefinition.Node node,
                                      String previousNodeName,
                                      List<String> commonUsernames,
                                      TraversalContext context) {
        List<String> visibleNames = new ArrayList<>();
        for (String username : commonUsernames) {
            SysUser summary = context.approverSummaries.get(username);
            if (summary != null && withinScope(summary, context.scope)) {
                visibleNames.add(StringUtils.hasText(summary.getName())
                        ? summary.getName() : summary.getUsername());
            }
        }
        String subject = visibleNames.isEmpty() ? "预计由同一人连续处理"
                : "预计由同一人（" + String.join("、", visibleNames) + "）连续处理";
        return "连续同人审批：节点[" + node.name() + "]与上一节点[" + previousNodeName + "]"
                + subject;
    }

    private List<SimulationApproverVo> representApprovers(List<String> usernames,
                                                          TraversalContext context) {
        List<SimulationApproverVo> views = new ArrayList<>(usernames.size());
        for (String username : usernames) {
            SysUser summary = context.approverSummaries.get(username);
            SimulationApproverVo vo = new SimulationApproverVo();
            if (summary != null && withinScope(summary, context.scope)) {
                vo.setVisible(true);
                vo.setId(summary.getId());
                vo.setUsername(summary.getUsername());
                vo.setName(summary.getName());
            } else {
                vo.setVisible(false);
            }
            views.add(vo);
        }
        return views;
    }

    private void visitCondition(ProcessDesignDefinition.ConditionNode node, TraversalContext context) {
        SimulationStepVo step = new SimulationStepVo();
        step.setNodeId(node.id());
        step.setNodeType(NODE_TYPE_CONDITION);
        step.setNodeName(node.name());
        applyParallelMembership(step, context);
        context.result.getSteps().add(step);

        ConditionNodeRules rules = toRules(node);
        ConditionDecisionEngine.Decision decision;
        try {
            validateConditionOperators(node, context.catalogFields);
            decision = ConditionDecisionEngine.decideDetailed(rules, context.snapshot);
        } catch (BusinessException failure) {
            failNode(context, step, node, messageOf(failure));
            throw TraversalStopped.INSTANCE;
        }
        List<SimulationBranchVo> branchViews = new ArrayList<>();
        for (ConditionDecisionEngine.BranchEvaluation evaluation : decision.evaluatedBranches()) {
            SimulationBranchVo branch = new SimulationBranchVo();
            branch.setBranchId(evaluation.branchId());
            branch.setBranchName(evaluation.branchName());
            branch.setMatched(evaluation.matched());
            branch.setDefaultBranch(false);
            branch.setEvaluated(true);
            branchViews.add(branch);
        }
        String defaultBranchId = node.defaultBranch() == null ? null : node.defaultBranch().id();
        if (decision.defaultBranch()) {
            SimulationBranchVo defaultView = new SimulationBranchVo();
            defaultView.setBranchId(decision.selectedBranchId());
            defaultView.setBranchName(defaultBranchName(node));
            defaultView.setMatched(true);
            defaultView.setDefaultBranch(true);
            defaultView.setEvaluated(false);
            branchViews.add(defaultView);
        } else if (defaultBranchId != null) {
            SimulationBranchVo defaultView = new SimulationBranchVo();
            defaultView.setBranchId(defaultBranchId);
            defaultView.setBranchName(defaultBranchName(node));
            defaultView.setMatched(false);
            defaultView.setDefaultBranch(true);
            defaultView.setEvaluated(false);
            branchViews.add(defaultView);
        }
        step.setBranches(branchViews);
        step.setSelectedBranchId(decision.selectedBranchId());
        step.setDefaultBranchSelected(decision.defaultBranch());
        step.setSelectedBranchName(decision.defaultBranch()
                ? defaultBranchName(node)
                : selectedBranchName(node, decision.selectedBranchId()));

        List<ProcessDesignDefinition.DesignNode> nextNodes = decision.defaultBranch()
                ? (node.defaultBranch() == null ? List.of() : node.defaultBranch().nodes())
                : node.branches().stream()
                        .filter(branch -> branch.id().equals(decision.selectedBranchId()))
                        .findFirst()
                        .map(ProcessDesignDefinition.Branch::nodes)
                        .orElse(List.of());
        traverse(nextNodes, context);
    }

    /** 与发布校验同口径：条件比较方式必须同时受字段类型与字段目录声明支持。 */
    private static void validateConditionOperators(
            ProcessDesignDefinition.ConditionNode node,
            Map<String, ConditionFieldDefinition> catalogFields) {
        for (ProcessDesignDefinition.Branch branch : node.branches()) {
            for (ProcessDesignDefinition.ConditionGroup group : branch.groups()) {
                for (ProcessDesignDefinition.Condition condition : group.conditions()) {
                    ConditionFieldDefinition field = catalogFields.get(condition.field());
                    if (field == null) {
                        continue;
                    }
                    if (field.parseOperator(condition.operator()) == null) {
                        throw new BusinessException(201,
                                "条件字段[" + field.displayName() + "]的比较方式无效");
                    }
                }
            }
        }
    }

    private static ConditionNodeRules toRules(ProcessDesignDefinition.ConditionNode node) {
        List<ConditionNodeRules.ConditionBranch> branches = new ArrayList<>();
        for (ProcessDesignDefinition.Branch branch : node.branches()) {
            List<ConditionNodeRules.ConditionGroup> groups = new ArrayList<>();
            for (ProcessDesignDefinition.ConditionGroup group : branch.groups()) {
                List<ConditionNodeRules.ConditionRule> conditions = new ArrayList<>();
                for (ProcessDesignDefinition.Condition condition : group.conditions()) {
                    conditions.add(new ConditionNodeRules.ConditionRule(
                            condition.field(), condition.operator(),
                            condition.value(), condition.valueTo()));
                }
                groups.add(new ConditionNodeRules.ConditionGroup(conditions));
            }
            branches.add(new ConditionNodeRules.ConditionBranch(branch.id(), branch.name(), groups));
        }
        String defaultBranchId = node.defaultBranch() == null ? null : node.defaultBranch().id();
        return new ConditionNodeRules(node.id(), node.name(), branches, defaultBranchId);
    }

    private static String defaultBranchName(ProcessDesignDefinition.ConditionNode node) {
        if (node.defaultBranch() != null && StringUtils.hasText(node.defaultBranch().name())) {
            return node.defaultBranch().name();
        }
        return "默认分支";
    }

    private static String selectedBranchName(ProcessDesignDefinition.ConditionNode node,
                                             String branchId) {
        for (ProcessDesignDefinition.Branch branch : node.branches()) {
            if (branch.id().equals(branchId)) {
                return StringUtils.hasText(branch.name()) ? branch.name() : branch.id();
            }
        }
        return branchId;
    }

    private static void failNode(TraversalContext context,
                                 SimulationStepVo step,
                                 ProcessDesignDefinition.DesignNode node,
                                 String message) {
        String reason = StringUtils.hasText(message) ? message : "模拟运行失败";
        step.setError(reason);
        if (!StringUtils.hasText(context.result.getError())) {
            context.result.setError(reason);
            context.result.setErrorNodeId(node.id());
            context.result.setErrorNodeName(node.name());
            context.result.setErrorPhase(context.startPhase ? PHASE_START : PHASE_MIDWAY);
        }
    }

    private static String messageOf(BusinessException failure) {
        if (failure == null) {
            return null;
        }
        return StringUtils.hasText(failure.getMessage()) ? failure.getMessage() : failure.getMsg();
    }

    private void persist(SimulationRunVo result, Map<String, Object> testData, Long operatorId) {
        String testDataJson = json(testData);
        requireJsonWithinLimit(testDataJson, "测试数据");
        // 先按落库前形状校验结果大小，避免超限后才在写库时失败（写完仍复验含 id/时间的最终形状）。
        requireJsonWithinLimit(json(result), "结果");
        ProcessTemplateSimulation row = new ProcessTemplateSimulation();
        row.setProcessTemplateId(result.getTemplateVersionId());
        row.setTemplateId(result.getTemplateId());
        row.setContentFingerprint(result.getContentFingerprint());
        row.setApplicantId(result.getApplicantId());
        row.setOperatorId(operatorId);
        row.setTestData(testDataJson);
        row.setSuccess(result.isSuccess() ? 1 : 0);
        row.setErrorMessage(truncate(result.getError(), ERROR_MESSAGE_LIMIT));
        row.setResult("{}");
        simulationRepository.save(row);
        result.setId(row.getId());
        result.setCreateTime(row.getCreateTime());
        String resultJson = json(result);
        requireJsonWithinLimit(resultJson, "结果");
        row.setResult(resultJson);
        simulationRepository.updateById(row);
    }

    private static void requireJsonWithinLimit(String text, String part) {
        if (text != null && text.getBytes(StandardCharsets.UTF_8).length > MAX_PERSISTED_JSON_BYTES) {
            throw new BusinessException(201, "模拟记录" + part + "超过大小上限");
        }
    }

    private static String json(Object value) {
        try {
            return MAPPER.writeValueAsString(value == null ? Map.of() : value);
        } catch (RuntimeException e) {
            return "{}";
        }
    }

    private static String truncate(String value, int limit) {
        if (value == null || value.length() <= limit) {
            return value;
        }
        return value.substring(0, limit);
    }

    private static SimulationApplicantVo toApplicantVo(SysUser user) {
        SimulationApplicantVo vo = new SimulationApplicantVo();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setName(StringUtils.hasText(user.getName()) ? user.getName() : user.getUsername());
        vo.setDeptId(user.getDeptId());
        vo.setDeptName(user.getDeptName());
        return vo;
    }

    private final class TraversalContext {
        private final SimulationRunVo result;
        private final DataScope scope;
        private final SysUser applicant;
        private final Map<String, Integer> nodeOrder = new LinkedHashMap<>();
        private final Map<String, SysUser> approverSummaries = new LinkedHashMap<>();
        private final Map<String, ConditionFieldDefinition> catalogFields = new LinkedHashMap<>();
        private final Set<String> parallelWarningKeys = new HashSet<>();
        private ConditionSnapshot snapshot;
        private List<String> previousApprovers;
        private String previousApprovalNodeId;
        private String previousApprovalNodeName;
        private ProcessDesignDefinition.ParallelMembership currentParallel;
        private List<PathApprovalRef> pathApprovalRefs;
        private boolean startPhase = true;
        private int approvalSteps;

        private TraversalContext(SimulationRunVo result,
                                 DataScope scope,
                                 SysUser applicant,
                                 ProcessDesignDefinition.Definition definition,
                                 List<ConditionFieldDefinition> catalog) {
            this.result = result;
            this.scope = scope;
            this.applicant = applicant;
            for (ConditionFieldDefinition field : catalog == null ? List.<ConditionFieldDefinition>of() : catalog) {
                if (field != null && StringUtils.hasText(field.field())) {
                    catalogFields.put(field.field(), field);
                }
            }
            List<ProcessDesignDefinition.Node> approvals =
                    ProcessDesignDefinition.approvalNodes(definition.nodes());
            for (int index = 0; index < approvals.size(); index++) {
                nodeOrder.put(approvals.get(index).id(), index + 1);
            }
        }

        /** 按需取审批人展示信息并缓存（只读组织用户表，不读业务记录）。 */
        private void ensureSummaries(List<String> usernames) {
            List<String> missing = new ArrayList<>();
            for (String username : usernames) {
                if (!approverSummaries.containsKey(username)) {
                    missing.add(username);
                }
            }
            if (missing.isEmpty()) {
                return;
            }
            for (SysUser summary : orgReadRepository.listUsersByUsernames(missing)) {
                if (summary.getUsername() != null) {
                    approverSummaries.put(summary.getUsername(), summary);
                }
            }
        }

        private int orderOf(String nodeId) {
            Integer order = nodeOrder.get(nodeId);
            return order == null ? 0 : order;
        }
    }

    private record PathApprovalRef(
            SimulationStepVo step, String nodeId, String nodeName, List<String> usernames) {
    }

    private static final class TraversalStopped extends RuntimeException {
        private static final TraversalStopped INSTANCE = new TraversalStopped();

        private TraversalStopped() {
            super(null, null, false, false);
        }
    }
}
