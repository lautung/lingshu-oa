package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.common.result.ResultCodeEnum;
import com.lautung.lingshu.oa.common.validation.ValidationMessages;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessAddSignTask;
import com.lautung.lingshu.oa.model.process.ProcessRecord;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport;import com.lautung.lingshu.oa.process.ProcessApprovalSupport.AddSignStatus;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport.AddSignType;
import com.lautung.lingshu.oa.process.ProcessEngineApproval;
import com.lautung.lingshu.oa.process.ProcessStartSupport;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshotService;
import com.lautung.lingshu.oa.process.exception.ProcessBlockRecorder;
import com.lautung.lingshu.oa.process.exception.VerifiableHandlerAnomaly;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallback;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallbackRegistry;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.process.cc.CarbonCopyWriter;
import com.lautung.lingshu.oa.process.membership.ApprovalMembership;
import com.lautung.lingshu.oa.process.membership.ApprovalMembershipResolver;
import com.lautung.lingshu.oa.process.pending.PendingWorklist;
import com.lautung.lingshu.oa.process.repository.OaProcessAddSignTaskRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRecordRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.process.service.OaProcessRecordService;
import com.lautung.lingshu.oa.vo.process.AddSignVo;
import com.lautung.lingshu.oa.vo.process.ApprovalExceptionReassignRequest;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalStart;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.TransferVo;
import org.flowable.common.engine.api.FlowableObjectNotFoundException;
import org.flowable.common.engine.api.FlowableTaskAlreadyClaimedException;
import org.flowable.common.engine.api.FlowableOptimisticLockingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 审批写入的唯一实现：账本、抄送、附件绑定、引擎命令的次序与事务边界都在这里。
 *
 * <p>发起带提交标识时，同一用户同一标识只对应一条审批。冲突兜底靠
 * {@code uk_oa_process_idempotency_key}；通用发起（{@link #startUp}）命中唯一索引的
 * 调用方必须在本类事务之外调用 {@link #startedOutcome}，否则新事务看不到对手已提交的行。
 * 业务发起（{@link #startBusiness}）不做重放识别，冲突交给业务单据生命周期（ADR 0075）。
 */
@Service
public class ApprovalWriter {

    private static final Logger log = LoggerFactory.getLogger(ApprovalWriter.class);
    /** 催办频控（ADR 0068）：同一审批 24 小时内最多一次（窗口常量与待处理催办标记同源）。 */
    private static final Duration URGE_COOLDOWN = ProcessApprovalSupport.URGE_MARK_WINDOW;

    private final ApprovalTemplate approvalTemplate;
    private final ApprovalEngine approvalEngine;
    private final AttachmentService attachmentService;
    private final CarbonCopyWriter carbonCopyWriter;
    private final ApprovalMembershipResolver membershipResolver;
    private final OaProcessRepository processRepository;
    private final OaProcessAddSignTaskRepository addSignTaskRepository;
    private final OaProcessRecordService processRecordService;
    private final OaProcessRecordRepository processRecordRepository;
    private final SysUserService sysUserService;
    private final BusinessApprovalCallbackRegistry businessCallbackRegistry;
    private final PendingWorklist pendingWorklist;
    private final ConditionSnapshotService conditionSnapshotService;
    private final ProcessBlockRecorder blockRecorder;

    public ApprovalWriter(
            ApprovalTemplate approvalTemplate,
            ApprovalEngine approvalEngine,
            AttachmentService attachmentService,
            CarbonCopyWriter carbonCopyWriter,
            ApprovalMembershipResolver membershipResolver,
            OaProcessRepository processRepository,
            OaProcessAddSignTaskRepository addSignTaskRepository,
            OaProcessRecordService processRecordService,
            OaProcessRecordRepository processRecordRepository,
            SysUserService sysUserService,
            BusinessApprovalCallbackRegistry businessCallbackRegistry,
            PendingWorklist pendingWorklist,
            ConditionSnapshotService conditionSnapshotService,
            ProcessBlockRecorder blockRecorder) {
        this.approvalTemplate = approvalTemplate;
        this.approvalEngine = approvalEngine;
        this.attachmentService = attachmentService;
        this.carbonCopyWriter = carbonCopyWriter;
        this.membershipResolver = membershipResolver;
        this.processRepository = processRepository;
        this.addSignTaskRepository = addSignTaskRepository;
        this.processRecordService = processRecordService;
        this.processRecordRepository = processRecordRepository;
        this.sysUserService = sysUserService;
        this.businessCallbackRegistry = businessCallbackRegistry;
        this.pendingWorklist = pendingWorklist;
        this.conditionSnapshotService = conditionSnapshotService;
        this.blockRecorder = blockRecorder;
    }

    @Transactional
    public Approval.StartOutcome startUp(SysUser user, ProcessFormVo processFormVo) {
        String idempotencyKey = normalizeIdempotencyKey(processFormVo.getIdempotencyKey());
        Process started = startedProcess(user, idempotencyKey);
        if (started != null) {
            return replayedOutcome(started);
        }

        // 只在真正新发起时检查表单结构：重复送达按 ADR 0032 返回第一条，不比对内容。
        requireWellFormedFormValues(processFormVo.getFormValues());
        requireFormValuesWithinLimit(processFormVo.getFormValues());

        ApprovalTemplate.PublishedApproval publication =
                approvalTemplate.resolveForInitiation(processFormVo.getProcessTemplateId());
        ProcessTemplate processTemplate = publication.template();

        // 已发布模板的动态必填（ADR 0035）：结构校验只保证 JSON 形状，这里才拿得到模板约束。
        // 仍在任何写入之前，201 的含义是「什么都没发生」。
        requireRequiredFieldsPresent(processTemplate.getFormProps(), processFormVo.getFormValues());

        // 发起事务内冻结条件字段快照（#576，ADR 0094）：后续分流只读本次快照。
        String conditionSnapshot = conditionSnapshotService.snapshotJson(
                user, processTemplate, processFormVo.getFormValues(), null, null);
        requireConditionSnapshotWithinLimit(conditionSnapshot);

        Process process = new Process();
        // 模板与类型快照都取自解析后的已发布模板：客户端提交的 processTypeId 不落审批行。
        process.setProcessTemplateId(processTemplate.getId());
        process.setProcessTypeId(processTemplate.getProcessTypeId());
        process.setStatus(1);
        process.setUserId(user.getId());
        process.setFormValues(processFormVo.getFormValues());
        process.setConditionSnapshot(conditionSnapshot);
        process.setTitle(ProcessStartSupport.title(user.getName(), processTemplate.getName()));
        process.setIdempotencyKey(idempotencyKey);
        processRepository.save(process);
        process.setProcessCode(
                ProcessStartSupport.processCode(System.currentTimeMillis(), process.getId()));

        carbonCopyWriter.copyAtStart(user, process.getId(), processFormVo.getCcUserIds());

        attachmentService.bindDraft(
                user, processFormVo.getAttachmentDraftId(), processFormVo.getAttachmentIds(), process.getId());

        String processInstanceId = startEngine(
                publication.processDefinitionId(),
                String.valueOf(process.getId()),
                ProcessStartSupport.engineVariables(processFormVo.getFormValues(), conditionSnapshot));

        List<ApprovalEngine.CurrentTask> currentTasks = approvalEngine.currentTasks(processInstanceId);
        process.setProcessInstanceId(processInstanceId);
        process.setDescription(ProcessStartSupport.waitingDescription(
                pendingWorklist.pendingHandlerNames(process, currentTasks)));
        processRepository.updateById(process);

        processRecordService.record(process.getId(), ProcessApprovalSupport.ApprovalAction.initiate(), user);
        blockRecorder.resolveStartBlocked(user.getId(), process.getProcessTemplateId());

        return new Approval.StartOutcome(
                process.getId(),
                processInstanceId,
                currentTasks.stream().map(ApprovalEngine.CurrentTask::taskId).toList());
    }

    /**
     * 业务发起（ADR 0067，#289）：业务域经 {@code BusinessApprovalStarter} 进入，次序：
     * 模板发布证据 → insert → 抄送 → 引擎 → 等待文案 → 账本，差异只有三处：业务键两列随行
     * 写入、表单值是提交快照（formShowData，不校验模板表单结构与动态必填）、不经附件绑定
     * （单据附件由各域票自行挂 oa_attachment.process_id）。模板与类型快照与通用发起同一口径
     * （都取自已解析发布模板）；模板按 oa_business_template 映射解析；发布证据在任何写入之前
     * 核验（201 = 什么都没发生）。
     *
     * <p>本方法不做同键重放识别（ADR 0075）：业务发起键的语义是「同一单据的同一提交」，
     * 只有单据自己的生命周期知道当前提交是哪一次；{@code uk_oa_process_idempotency_key}
     * 的冲突原样上抛，由调用方在事务回滚后到事务外判定。
     */
    @Transactional
    public Approval.StartOutcome startBusiness(
            BusinessApprovalStart command, String idempotencyKey, Long templateId) {
        ApprovalTemplate.PublishedApproval publication =
                approvalTemplate.resolveForBusinessInitiation(command.businessType(), templateId);
        String formValues = ProcessStartSupport.businessFormValues(command.summaryText());
        requireFormValuesWithinLimit(formValues);
        String conditionSnapshot = conditionSnapshotService.snapshotJson(
                command.applicant(), publication.template(), formValues,
                command.businessType(), command.businessId());
        requireConditionSnapshotWithinLimit(conditionSnapshot);

        Process process = new Process();
        process.setProcessTemplateId(publication.template().getId());
        process.setProcessTypeId(publication.template().getProcessTypeId());
        process.setBusinessType(command.businessType());
        process.setBusinessId(command.businessId());
        process.setStatus(1);
        process.setUserId(command.applicant().getId());
        process.setFormValues(formValues);
        process.setConditionSnapshot(conditionSnapshot);
        process.setTitle(ProcessStartSupport.title(
                command.applicant().getName(), publication.template().getName()));
        process.setIdempotencyKey(idempotencyKey);
        processRepository.save(process);
        process.setProcessCode(
                ProcessStartSupport.processCode(System.currentTimeMillis(), process.getId()));

        carbonCopyWriter.copyAtStart(command.applicant(), process.getId(), command.ccUserIds());

        // 业务附件快照（#383，ADR 0072）：在 oa_process 落库之后、引擎启动之前复制，填补
        // 「引擎已启动而快照未复制」的缝隙；业务附件行保持业务归属不动，审批持有独立对象。
        // 一张单据可能有多张发票、每张各是一组业务键，所以按组逐一复制。
        for (var snapshot : command.attachmentSnapshots()) {
            attachmentService.copyBusinessAttachmentsToProcess(
                    snapshot.businessType(), snapshot.businessId(), process.getId(),
                    command.applicant().getId(), snapshot.attachmentIds());
        }

        String processInstanceId = startEngine(
                publication.processDefinitionId(),
                String.valueOf(process.getId()),
                ProcessStartSupport.engineVariables(process.getFormValues(), conditionSnapshot));

        List<ApprovalEngine.CurrentTask> currentTasks = approvalEngine.currentTasks(processInstanceId);
        process.setProcessInstanceId(processInstanceId);
        process.setDescription(ProcessStartSupport.waitingDescription(
                pendingWorklist.pendingHandlerNames(process, currentTasks)));
        processRepository.updateById(process);

        processRecordService.record(
                process.getId(), ProcessApprovalSupport.ApprovalAction.initiate(), command.applicant());
        blockRecorder.resolveStartBlocked(command.applicant().getId(), process.getProcessTemplateId());

        return new Approval.StartOutcome(
                process.getId(),
                processInstanceId,
                currentTasks.stream().map(ApprovalEngine.CurrentTask::taskId).toList());
    }

    /**
     * 发起引擎调用：条件判断在发起时可能被排他网关触发（#576）。条件判断抛出的
     * {@link BusinessException}(201) 会被 Flowable 包装，这里还原成 201 明确失败并回滚事务。
     */
    private String startEngine(String processDefinitionId, String businessKey, Map<String, Object> variables) {
        try {
            return approvalEngine.start(processDefinitionId, businessKey, variables);
        } catch (RuntimeException failure) {
            throw translateConditionFailure(failure);
        }
    }

    private void completeTask(String taskId) {
        try {
            approvalEngine.complete(taskId);
        } catch (RuntimeException failure) {
            throw translateConditionFailure(failure);
        }
    }

    private static RuntimeException translateConditionFailure(RuntimeException failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof BusinessException businessException) {
                return businessException;
            }
            current = current.getCause();
        }
        return failure;
    }

    /**
     * 业务审批终态回调（ADR 0067，#289）：审批动作同一事务内、账本更新之后调用
     * （四个调用点都在终态 updateById 之后）；同值 no-op 与异值回滚由回调实现按单据
     * 自己的状态仲裁，抛错回滚整个动作（含引擎动作）。通用审批（无业务键）与中间
     * 节点（status 仍为 1）不回调。
     */
    private void notifyBusinessTerminal(Process process) {
        BusinessApprovalOutcome outcome = BusinessApprovalOutcome.ofStatus(process.getStatus());
        if (outcome == null) {
            return;
        }
        BusinessApprovalCallback callback = businessCallbackRegistry.get(process.getBusinessType());
        if (callback == null) {
            return;
        }
        callback.onTerminal(process.getBusinessId(), outcome);
    }

    /**
     * 幂等命中后的读取：调用方必须已经脱离 {@link #startUp} 的事务（通常由
     * {@code DuplicateKeyException} 触发），否则读不到对手已提交的那一行。
     * 找不到返回 {@code null}，让调用方把原来的唯一约束异常抛出去。
     */
    @Transactional(readOnly = true)
    public Approval.StartOutcome startedOutcome(SysUser user, String rawIdempotencyKey) {
        if (user == null || user.getId() == null || rawIdempotencyKey == null) {
            return null;
        }
        Process started = startedProcess(user, normalizeIdempotencyKey(rawIdempotencyKey));
        return started == null ? null : replayedOutcome(started);
    }

    private Process startedProcess(SysUser user, String idempotencyKey) {
        if (idempotencyKey == null || user == null || user.getId() == null) {
            return null;
        }
        return processRepository.findByIdempotencyKey(user.getId(), idempotencyKey).orElse(null);
    }

    private Approval.StartOutcome replayedOutcome(Process process) {
        log.info("Start replay hit idempotency_key={} processId={}",
                process.getIdempotencyKey(), process.getId());
        List<ApprovalEngine.CurrentTask> currentTasks = StringUtils.hasText(process.getProcessInstanceId())
                ? approvalEngine.currentTasks(process.getProcessInstanceId())
                : List.of();
        return new Approval.StartOutcome(
                process.getId(),
                process.getProcessInstanceId(),
                currentTasks.stream().map(ApprovalEngine.CurrentTask::taskId).toList());
    }

    private static String normalizeIdempotencyKey(String rawIdempotencyKey) {
        if (rawIdempotencyKey == null) {
            return null;
        }
        String idempotencyKey = rawIdempotencyKey.trim();
        if (idempotencyKey.isEmpty()) {
            throw new BusinessException(201, "提交标识不能为空");
        }
        if (idempotencyKey.length() > ProcessStartSupport.MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new BusinessException(201, "提交标识过长");
        }
        return idempotencyKey;
    }

    private static void requireWellFormedFormValues(String formValues) {
        if (!ProcessStartSupport.isValidFormValues(formValues)) {
            throw new BusinessException(201, "表单内容格式无效");
        }
    }

    private static void requireFormValuesWithinLimit(String formValues) {
        if (!ProcessStartSupport.isFormValuesWithinLimit(formValues)) {
            throw new BusinessException(201, "表单内容过长");
        }
    }

    /** 条件字段快照在写 oa_process 前的显式大小校验（校验先于写，201 = 什么都没发生）。 */
    private static void requireConditionSnapshotWithinLimit(String conditionSnapshot) {
        if (!ProcessStartSupport.isConditionSnapshotWithinLimit(conditionSnapshot)) {
            throw new BusinessException(201, "条件字段快照过长");
        }
    }

    private static void requireRequiredFieldsPresent(String formProps, String formValues) {
        List<String> messages = ProcessStartSupport.missingRequiredMessages(formProps, formValues);
        if (!messages.isEmpty()) {
            throw new BusinessException(201, ValidationMessages.join(messages));
        }
    }

    /**
     * 处理动作（#288 起 id 双关）：taskId 命中加签任务行走加签路径（计数/批次完成/整条拒绝），
     * 否则走引擎任务路径（认领 + complete/rejectToEnd）。两条路径共用同一端口形状。
     */
    @Transactional
    public Approval.DecisionOutcome approve(SysUser user, ApprovalVo approvalVo) {
        requireStatusInDomain(approvalVo);
        // 事务首条 SQL 锁 oa_process 主行：使全部审批写路径（approve / addSign / withdraw / transfer）
        // 遵循统一单向锁序 oa_process → oa_process_add_sign_task / ACT_RU_*，消除反向锁环死锁，
        // 同时确保 InnoDB RR 读视图建立在获锁之后（#302）。
        Process process = lockApprovableProcess(user, approvalVo);
        Long signTaskId = parseSignTaskId(approvalVo.getTaskId());
        if (signTaskId != null) {
            ProcessAddSignTask signTask = resolveSignTask(signTaskId, process.getId());
            if (signTask != null) {
                return approveSignTask(user, process, signTask, approvalVo.getStatus());
            }
        }
        return approveEngineTask(user, process, approvalVo);
    }

    private Approval.DecisionOutcome approveEngineTask(SysUser user, Process process, ApprovalVo approvalVo) {
        requireCurrentApprover(user, process, approvalVo.getTaskId());
        String completedNodeId = approvalEngine.taskNodeId(approvalVo.getTaskId());
        try {
            // 处理动作本身认领（ADR 0069）：候选用户处理时先写 assignee，历史证据随之完整；
            // 并发后到者（认领冲突/乐观锁/任务已被处理掉）按「已被其他人处理」命名拒绝。
            approvalEngine.claim(approvalVo.getTaskId(), user.getUsername());
            if (approvalVo.getStatus() != null && approvalVo.getStatus() == 1) {
                completeTask(approvalVo.getTaskId());
            } else {
                // 整实例拒绝收尾（#598）：其他并行路径的活动任务一并取消并记录原因，
                // 未完成加签任务随审批终态销毁。
                approvalEngine.rejectToEnd(
                        approvalVo.getTaskId(), ProcessApprovalSupport.REJECT_CANCEL_REASON);
                destroyPendingSignTasks(process.getId(), ProcessApprovalSupport.REJECT_CANCEL_REASON);
            }
        } catch (ProcessEngineApproval.MissingEndEventException e) {
            throw new BusinessException(201, "流程缺少结束节点，无法拒绝审批");
        } catch (FlowableTaskAlreadyClaimedException
                | FlowableOptimisticLockingException
                | FlowableObjectNotFoundException e) {
            throw new BusinessException(201, "该审批已被其他人处理");
        }

        processRecordService.record(
                approvalVo.getProcessId(),
                ProcessApprovalSupport.ApprovalAction.decision(approvalVo.getStatus()),
                user);

        List<ApprovalEngine.CurrentTask> nextTasks =
                approvalEngine.currentTasks(process.getProcessInstanceId());
        ProcessApprovalSupport.applyOutcome(
                process,
                approvalVo.getStatus(),
                pendingWorklist.pendingHandlerNames(process, nextTasks),
                !nextTasks.isEmpty());
        processRepository.updateById(process);
        notifyBusinessTerminal(process);
        resolveBlocksAfterAdvance(process, completedNodeId, nextTasks);

        return new Approval.DecisionOutcome(
                process.getId(),
                process.getStatus(),
                nextTasks.stream().map(ApprovalEngine.CurrentTask::taskId).toList());
    }

    /**
     * 加签任务的处理路径（#288，ADR 0068）：加签人对自己的未决加签任务通过或拒绝。
     * 通过=计数（全部通过才触发批次收口）；拒绝=对配对引擎任务 rejectToEnd，整条审批拒绝，
     * 剩余未决加签任务销毁，后加签原处理人已记账的通过保留。
     * 调用方 {@link #approve} 已在事务首条 SQL 锁住 {@code oa_process} 主行（#302），
     * 保证 InnoDB RR 读视图建立在获锁之后，且全路径锁序统一为 {@code oa_process} → 其余表。
     */
    private Approval.DecisionOutcome approveSignTask(
            SysUser user, Process process, ProcessAddSignTask signTask, Integer status) {
        if (!user.getId().equals(signTask.getAssigneeId())) {
            throw new BusinessException(ResultCodeEnum.FORBIDDEN);
        }
        // 条件更新收敛并发：重复提交或批次已被对手收口的后来者拿到 0 行，命名拒绝。
        int updated = addSignTaskRepository.transitionPendingStatus(
                signTask.getId(),
                AddSignStatus.PENDING.name(),
                status != null && status == 1
                        ? AddSignStatus.APPROVED.name()
                        : AddSignStatus.REJECTED.name());
        if (updated == 0) {
            throw new BusinessException(201, "该审批已被其他人处理");
        }
        processRecordService.record(process.getId(), ProcessApprovalSupport.ApprovalAction.decision(status), user);

        if (status != null && status == 1) {
            return settleBatchIfComplete(process, signTask);
        }

        // 任一加签人拒绝：整条审批拒绝（原处理人的通过记录保留，不删不改）。
        try {
            approvalEngine.rejectToEnd(
                    signTask.getEngineTaskId(), ProcessApprovalSupport.REJECT_CANCEL_REASON);
        } catch (ProcessEngineApproval.MissingEndEventException e) {
            throw new BusinessException(201, "流程缺少结束节点，无法拒绝审批");
        } catch (FlowableObjectNotFoundException e) {
            throw new BusinessException(201, "该审批已被其他人处理");
        }
        destroyPendingSignTasks(process.getId(), ProcessApprovalSupport.REJECT_CANCEL_REASON);
        ProcessApprovalSupport.applyOutcome(process, status, List.of(), false);
        processRepository.updateById(process);
        notifyBusinessTerminal(process);
        blockRecorder.resolveForProcess(process.getId());
        return new Approval.DecisionOutcome(process.getId(), process.getStatus(), List.of());
    }

    /**
     * 批次收口（#288）：本批次还有未决行则只计数返回；全部通过后——前加签解挂回原处理人
     * （引擎任务原样活动，等待文案回原处理人），后加签用已记账的通过完成当前节点进入下一节点。
     * 收口判定用锁定读（FOR UPDATE）：并发最后两人不再互相看不见对方的通过而双双搁置。
     */
    private Approval.DecisionOutcome settleBatchIfComplete(Process process, ProcessAddSignTask signTask) {
        List<ProcessAddSignTask> stillPending = addSignTaskRepository.listPendingBatchForUpdate(
                signTask.getEngineTaskId(), signTask.getBatchNo(), AddSignStatus.PENDING.name());
        if (!stillPending.isEmpty()) {
            return new Approval.DecisionOutcome(process.getId(), process.getStatus(), List.of());
        }
        if (AddSignType.BEFORE.name().equals(signTask.getSignType())) {
            refreshWaitingDescription(process);
            processRepository.updateById(process);
            return new Approval.DecisionOutcome(
                    process.getId(), process.getStatus(), List.of(signTask.getEngineTaskId()));
        }
        String completedNodeId = approvalEngine.taskNodeId(signTask.getEngineTaskId());
        try {
            completeTask(signTask.getEngineTaskId());
        } catch (FlowableObjectNotFoundException e) {
            throw new BusinessException(201, "该审批已被其他人处理");
        }
        List<ApprovalEngine.CurrentTask> nextTasks =
                approvalEngine.currentTasks(process.getProcessInstanceId());
        ProcessApprovalSupport.applyOutcome(
                process, 1, pendingWorklist.pendingHandlerNames(process, nextTasks), !nextTasks.isEmpty());
        processRepository.updateById(process);
        notifyBusinessTerminal(process);
        resolveBlocksAfterAdvance(process, completedNodeId, nextTasks);
        return new Approval.DecisionOutcome(
                process.getId(),
                process.getStatus(),
                nextTasks.stream().map(ApprovalEngine.CurrentTask::taskId).toList());
    }

    /** 加签任务 id 形态识别（纯解析、无 DB 访问）：仅数字字符串可能是加签任务主键。 */
    private static Long parseSignTaskId(String taskId) {
        if (!StringUtils.hasText(taskId)) {
            return null;
        }
        try {
            return Long.parseLong(taskId.trim());
        } catch (NumberFormatException notAnEngineTaskId) {
            return null;
        }
    }

    /** 加签任务的行级识别：命中本审批的加签任务才走加签路径，其余归引擎路径。 */
    private ProcessAddSignTask resolveSignTask(long signTaskId, Long processId) {
        ProcessAddSignTask signTask = addSignTaskRepository.getById(signTaskId);
        return signTask != null && processId.equals(signTask.getProcessId()) ? signTask : null;
    }

    /** 审批终态时未决加签任务的收场（拒绝/撤回共用）：全部销毁并记录取消原因，不进任何人的待处理。 */
    private void destroyPendingSignTasks(Long processId, String cancelReason) {
        addSignTaskRepository.destroyPendingByProcessId(
                processId, AddSignStatus.PENDING.name(), AddSignStatus.DESTROYED.name(), cancelReason);
    }

    private static void requireStatusInDomain(ApprovalVo approvalVo) {
        Integer status = approvalVo == null ? null : approvalVo.getStatus();
        if (status == null || (status != 1 && status != -1)) {
            throw new BusinessException(201, "审批状态只能为 1（通过）或 -1（拒绝）");
        }
    }

    /**
     * 撤回（ADR 0068，#287）：仅申请人、仅审批中；结束运行时实例，状态落 -2 已撤回，
     * 写 WITHDRAW 账本。校验先于写：所有 201 的含义都是「确定未提交」。
     * 已处理行、附件与抄送一律不动（保留面完整），撤回不可恢复，重新提交是另一次审批。
     */
    @Transactional
    public Approval.WithdrawOutcome withdraw(SysUser user, Long processId) {
        // 先锁 oa_process 主行再调 Flowable cancel 与销毁加签任务（#302）：与 approve / transfer / addSign
        // 保持同一单向锁序（oa_process -> 其余表），消除 ACT_RU_* <-> oa_process 反向锁环死锁。
        Process process = lockApplicantActiveProcess(user, processId, "撤回审批", "撤回");
        try {
            approvalEngine.cancel(process.getProcessInstanceId(), "申请人撤回");
        } catch (FlowableObjectNotFoundException e) {
            // 校验与取消之间，并发对手（通过/拒绝）已经结束实例：本侧确定未提交。
            throw new BusinessException(201, "该审批已被其他人处理");
        }
        ProcessApprovalSupport.applyWithdrawn(process);
        processRepository.updateById(process);
        // 未决加签任务随终态销毁（#288/#598）：加签等待面不越过撤回存活。
        destroyPendingSignTasks(processId, ProcessApprovalSupport.WITHDRAW_CANCEL_REASON);
        processRecordService.record(processId, ProcessApprovalSupport.ApprovalAction.withdraw(), user);
        notifyBusinessTerminal(process);
        blockRecorder.resolveForProcess(processId);
        return new Approval.WithdrawOutcome(processId, process.getStatus());
    }

    /**
     * 转办（ADR 0068，#288）：当前处理人把审批永久交给一个启用用户（不能本人/申请人）。
     * 写 TRANSFER 账本（target=目标）；原处理人成为转办经手人（只读，经账本推导）；
     * 不设转回与接受态；引擎侧经 ApprovalEngine.reassign 改派（转办人候选身份一并移除）。
     * 校验先于写：所有 201 的含义都是「确定未提交」。
     */
    @Transactional
    public Approval.TransferOutcome transfer(SysUser user, Long processId, TransferVo transferVo) {
        ActionableHandler handler = requireActionableHandler(
                user, processId, transferVo == null ? null : transferVo.getTaskId(), "转办");
        Process process = handler.process();
        String engineTaskId = handler.engineTaskId();
        SysUser target = requireTransferTarget(
                user, process, transferVo == null ? null : transferVo.getTargetUserId());
        requireCountersignTransferAllowed(process, engineTaskId, target);
        try {
            approvalEngine.reassign(engineTaskId, user.getUsername(), target.getUsername());
        } catch (FlowableObjectNotFoundException e) {
            // 校验与改派之间，并发对手已经处理掉任务：本侧确定未提交。
            throw new BusinessException(201, "该审批已被其他人处理");
        }
        processRecordService.record(
                processId,
                ProcessApprovalSupport.ApprovalAction.transfer(target.getId(), target.getName()),
                user);
        refreshWaitingDescription(process);
        processRepository.updateById(process);
        return new Approval.TransferOutcome(processId, process.getStatus());
    }

    /**
     * 受限改派（#602，P4b）：仅在任务处理人存在可核实异常（账号停用/人员不存在/候选人均不可用）
     * 时，由具备独立权限的管理员把未完成任务改派给新的启用用户。正常处理人拒绝改派（沿用转办），
     * 必填原因并记录原处理人、新处理人、操作者与时间；不重置任何已完成决定。
     * 锁序与 approve/transfer/addSign 一致：事务首条 SQL 锁 oa_process 主行。
     */
    @Transactional
    public void reassignException(SysUser actor, ApprovalExceptionReassignRequest request) {
        if (actor == null || actor.getId() == null) {
            throw new BusinessException(ResultCodeEnum.FORBIDDEN);
        }
        if (request == null || request.getProcessId() == null) {
            throw new BusinessException(201, "审批不存在");
        }
        String taskId = request.getTaskId() == null ? null : request.getTaskId().trim();
        if (!StringUtils.hasText(taskId)) {
            throw new BusinessException(201, "待办任务标识不能为空");
        }
        String reason = normalizeReassignReason(request.getReason());
        Process process = processRepository.findByIdForUpdate(request.getProcessId()).orElse(null);
        if (process == null) {
            throw new BusinessException(201, "审批不存在");
        }
        if (!Integer.valueOf(1).equals(process.getStatus())
                || !StringUtils.hasText(process.getProcessInstanceId())) {
            throw new BusinessException(201, "只有审批中的审批可以改派");
        }
        Long signTaskId = parseSignTaskId(taskId);
        if (signTaskId != null) {
            ProcessAddSignTask signTask = resolveSignTask(signTaskId, process.getId());
            if (signTask != null) {
                reassignSignTask(actor, process, signTask, request, reason);
                return;
            }
        }
        reassignEngineTask(actor, process, taskId, request, reason);
    }

    private static String normalizeReassignReason(String raw) {
        String reason = raw == null ? "" : raw.trim();
        if (reason.isEmpty()) {
            throw new BusinessException(201, "改派原因不能为空");
        }
        if (reason.length() > ApprovalExceptionReassignRequest.MAX_REASON_LENGTH) {
            throw new BusinessException(201, "改派原因过长");
        }
        return reason;
    }

    private void reassignEngineTask(SysUser actor, Process process, String taskId,
                                    ApprovalExceptionReassignRequest request, String reason) {
        ApprovalEngine.CurrentTask task = approvalEngine.currentTasks(process.getProcessInstanceId()).stream()
                .filter(candidate -> candidate != null && taskId.equals(candidate.taskId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(201, "待办任务不属于当前审批或已失效"));
        VerifiableHandlerAnomaly anomaly =
                VerifiableHandlerAnomaly.ofEngineTask(task, this::userByUsername);
        if (anomaly == null) {
            throw new BusinessException(201, "当前处理人账号正常，请使用转办");
        }
        SysUser target = requireReassignTarget(actor, process, request.getTargetUserId(), anomaly.userId());
        requireReassignCountersignAllowed(process, taskId, target);
        requireReassignTargetNotPendingAddSigner(process, taskId, target, null);
        try {
            approvalEngine.reassign(taskId, anomaly.username(), target.getUsername());
        } catch (FlowableObjectNotFoundException e) {
            throw new BusinessException(201, "该审批已被其他人处理");
        }
        recordReassign(actor, process, anomaly, target, reason);
        refreshWaitingDescription(process);
        processRepository.updateById(process);
    }

    private void reassignSignTask(SysUser actor, Process process, ProcessAddSignTask signTask,
                                  ApprovalExceptionReassignRequest request, String reason) {
        if (!AddSignStatus.PENDING.name().equals(signTask.getStatus())) {
            throw new BusinessException(201, "待办任务不属于当前审批或已失效");
        }
        SysUser oldUser = signTask.getAssigneeId() == null ? null : sysUserService.getById(signTask.getAssigneeId());
        VerifiableHandlerAnomaly anomaly =
                VerifiableHandlerAnomaly.ofSignTask(signTask.getAssigneeId(), oldUser);
        if (anomaly == null) {
            throw new BusinessException(201, "当前处理人账号正常，请使用转办");
        }
        SysUser target = requireReassignTarget(actor, process, request.getTargetUserId(), anomaly.userId());
        requireReassignCountersignAllowed(process, signTask.getEngineTaskId(), target);
        requireReassignTargetNotPendingAddSigner(process, signTask.getEngineTaskId(), target, signTask.getId());
        signTask.setAssigneeId(target.getId());
        addSignTaskRepository.updateById(signTask);
        recordReassign(actor, process, anomaly, target, reason);
        refreshWaitingDescription(process);
        processRepository.updateById(process);
    }

    private void recordReassign(SysUser actor, Process process, VerifiableHandlerAnomaly anomaly,
                                SysUser target, String reason) {
        processRecordService.record(
                process.getId(),
                ProcessApprovalSupport.ApprovalAction.reassign(
                        anomaly.userId(),
                        StringUtils.hasText(anomaly.displayName()) ? anomaly.displayName() : anomaly.username(),
                        target.getId(), displayName(target), reason),
                actor);
    }

    private SysUser requireReassignTarget(SysUser actor, Process process, Long targetUserId, Long oldUserId) {
        if (targetUserId == null) {
            throw new BusinessException(201, "改派目标不能为空");
        }
        if (targetUserId.equals(actor.getId())) {
            throw new BusinessException(201, "不能改派给自己");
        }
        if (targetUserId.equals(process.getUserId())) {
            throw new BusinessException(201, "不能改派给申请人");
        }
        if (oldUserId != null && targetUserId.equals(oldUserId)) {
            throw new BusinessException(201, "改派目标不能是原处理人");
        }
        SysUser target = sysUserService.getById(targetUserId);
        if (target == null || !Integer.valueOf(1).equals(target.getStatus())) {
            throw new BusinessException(201, "改派目标不存在或已停用");
        }
        return target;
    }

    private void requireReassignCountersignAllowed(Process process, String engineTaskId, SysUser target) {
        if (!StringUtils.hasText(engineTaskId)) {
            return;
        }
        ApprovalEngine.CountersignContext context =
                approvalEngine.countersignContext(process.getProcessInstanceId(), engineTaskId);
        if (context == null || context.roster().isEmpty()) {
            return;
        }
        if (context.roster().contains(target.getUsername())) {
            throw new BusinessException(201, "不能改派给同节点其他会签人");
        }
        if (context.sameNodeAssignees().contains(target.getUsername())) {
            throw new BusinessException(201, "该用户在本节点已有待处理任务，不能重复改派");
        }
    }

    /**
     * 受限改派目标不得已是同一引擎任务（同批次/同节点加签）上的其他未决加签人（评审 OCR2 S1）：
     * 或签节点没有冻结会签名单，仅靠会签名单检查会允许两条 PENDING 加签行落到同一人；
     * 改派引擎任务时同一检查同样拒绝已挂起等待的加签人。
     */
    private void requireReassignTargetNotPendingAddSigner(
            Process process, String engineTaskId, SysUser target, Long currentSignTaskId) {
        if (!StringUtils.hasText(engineTaskId) || target == null || target.getId() == null) {
            return;
        }
        List<ProcessAddSignTask> pending =
                addSignTaskRepository.listPendingByEngineTaskIds(List.of(engineTaskId));
        if (pending == null) {
            return;
        }
        for (ProcessAddSignTask row : pending) {
            if (row == null || row.getAssigneeId() == null) {
                continue;
            }
            if (!process.getId().equals(row.getProcessId())) {
                continue;
            }
            if (currentSignTaskId != null && currentSignTaskId.equals(row.getId())) {
                continue;
            }
            if (target.getId().equals(row.getAssigneeId())) {
                throw new BusinessException(201, "该用户在本节点已有待处理任务，不能重复改派");
            }
        }
    }

    private SysUser userByUsername(String username) {
        if (!StringUtils.hasText(username)) {
            return null;
        }
        List<SysUser> users = sysUserService.listByUsernames(List.of(username));
        if (users == null || users.isEmpty()) {
            return null;
        }
        return users.stream()
                .filter(user -> user != null && username.equals(user.getUsername()))
                .findFirst()
                .orElse(null);
    }

    private static String displayName(SysUser user) {
        if (user == null) {
            return null;
        }
        if (StringUtils.hasText(user.getName())) {
            return user.getName();
        }
        return StringUtils.hasText(user.getUsername()) ? user.getUsername() : null;
    }

    /**
     * 加签（ADR 0068，#288/#302）：当前处理人指定 1..N 个加签人（不能本人/申请人，会签口径全部通过）。
     * 前加签：原任务保持活动但挂起（成员资格挂起标记），加签人全部通过后解挂回原处理人；
     * 后加签：原处理人的通过先记账（APPROVE 账本行）但引擎任务不完成，批次全部通过后才完成当前节点。
     * 加签不注入 BPMN、不改已发布产物；加签人不能再加签、同一批次进行中不能再加签（可动作引擎任务
     * 门槛统一拒绝）。并发互斥靠先锁 {@code oa_process} 主行（SELECT ... FOR UPDATE）串行化：
     * 持锁后重判状态/成员/挂起并算 {@code nextBatchNo}、插行与更新描述，避免双 PENDING 批次。
     */
    @Transactional
    public Approval.AddSignOutcome addSign(SysUser user, Long processId, AddSignVo addSignVo) {
        // 超大名单在获锁前快失败，避免异常入参拉长行锁占用；HTTP 入口同时受 AddSignVo @Size 约束。
        List<Long> rawAssigneeIds = addSignVo == null ? null : addSignVo.getAssigneeIds();
        if (rawAssigneeIds != null && rawAssigneeIds.size() > AddSignVo.MAX_ASSIGNEES) {
            throw new BusinessException(201, "单次加签人数不能超过" + AddSignVo.MAX_ASSIGNEES + "人");
        }
        // 事务首条 SQL 锁 oa_process 主行：既串行化并发加签，也确保 InnoDB RR 下后续加签表读
        // 在获锁之后建立读视图，不会读到并发对手提交前的旧快照。
        ActionableHandler handler = requireActionableHandler(
                user, processId, addSignVo == null ? null : addSignVo.getTaskId(), "加签");
        Process process = handler.process();
        String engineTaskId = handler.engineTaskId();
        AddSignType signType = requireAddSignType(addSignVo == null ? null : addSignVo.getSignType());
        Set<Long> requestedAssigneeIds = requireRequestedAddSignIds(user, rawAssigneeIds);
        List<SysUser> targets = requireAddSignTargets(process, requestedAssigneeIds);
        int batchNo = nextBatchNo(engineTaskId);

        List<Long> signTaskIds = new ArrayList<>();
        for (SysUser target : targets) {
            ProcessAddSignTask signTask = new ProcessAddSignTask();
            signTask.setProcessId(processId);
            signTask.setEngineTaskId(engineTaskId);
            signTask.setBatchNo(batchNo);
            signTask.setSignType(signType.name());
            signTask.setAssigneeId(target.getId());
            signTask.setStatus(AddSignStatus.PENDING.name());
            addSignTaskRepository.save(signTask);
            signTaskIds.add(signTask.getId());
        }

        // 后加签：原处理人的通过先记账（ADR 0068）——引擎任务不完成，批次全部通过后才用它收口。
        if (signType == AddSignType.AFTER) {
            processRecordService.record(processId, ProcessApprovalSupport.ApprovalAction.decision(1), user);
        }
        String targetNames = targets.stream().map(SysUser::getName).collect(Collectors.joining("、"));
        processRecordService.record(processId, ProcessApprovalSupport.ApprovalAction.addSign(targetNames), user);

        process.setDescription(ProcessApprovalSupport.addSignWaitingDescription(
                targets.stream().map(SysUser::getName).toList()));
        processRepository.updateById(process);
        return new Approval.AddSignOutcome(processId, batchNo, signTaskIds);
    }

    /**
     * 催办（ADR 0068/0076，#287/#298/#470）：仅申请人、仅审批中；同一审批 24 小时内最多一次。
     * 首条 SQL 锁 {@code oa_process} 主行串行化并发催办及与撤回/审批终态的竞态，并保证 InnoDB
     * RR 下频控查询的读视图在获锁后建立。对象是待处理名单的显示名
     * （{@link PendingWorklist#pendingHandlerNames(Process)}）——引擎 assignee/候选人、
     * BEFORE 挂起的原处理人、未认领候选人与 PENDING 加签人都在，AFTER 批次已记账通过的
     * 原处理人出局。写 URGE 账本带对象姓名；不改状态、不发通知，白名单保证它不进任何人的已处理。
     */
    @Transactional
    public Approval.UrgeOutcome urge(SysUser user, Long processId) {
        Process process = lockApplicantActiveProcess(user, processId, "催办审批", "催办");
        requireUrgeNotInCooldown(processId);
        List<String> targetNames = pendingWorklist.pendingHandlerNames(process);
        String joined = String.join("、", targetNames);
        processRecordService.record(
                processId,
                ProcessApprovalSupport.ApprovalAction.urge(joined.isEmpty() ? null : joined),
                user);
        return new Approval.UrgeOutcome(processId);
    }

    /** 申请人动作（撤回/催办）共有前置：首条 SQL 锁 oa_process 主行，保证 oa_process → 其余表锁序与 InnoDB RR 读视图。 */
    private Process lockApplicantActiveProcess(
            SysUser user, Long processId, String applicantLabel, String activeLabel) {
        validateApplicantRequest(user, processId, applicantLabel);
        return validateApplicantActiveProcess(
                user, processRepository.findByIdForUpdate(processId).orElse(null), applicantLabel, activeLabel);
    }

    private static void validateApplicantRequest(SysUser user, Long processId, String applicantLabel) {
        if (user == null || user.getId() == null || processId == null) {
            throw new BusinessException(201, "只有申请人可以" + applicantLabel);
        }
    }

    private static Process validateApplicantActiveProcess(
            SysUser user, Process process, String applicantLabel, String activeLabel) {
        if (process == null) {
            throw new BusinessException(201, "审批不存在");
        }
        if (!user.getId().equals(process.getUserId())) {
            throw new BusinessException(201, "只有申请人可以" + applicantLabel);
        }
        if (!Integer.valueOf(1).equals(process.getStatus())
                || !StringUtils.hasText(process.getProcessInstanceId())) {
            throw new BusinessException(201, "只有审批中的审批可以" + activeLabel);
        }
        return process;
    }

    /** 催办频控（ADR 0068）：查账本最近一次 URGE（LIMIT 1，不整段取回），24 小时内已有则命名拒绝。 */
    private void requireUrgeNotInCooldown(Long processId) {
        ProcessRecord latestUrge = processRecordRepository
                .findLatestByAction(processId, ProcessApprovalSupport.ApprovalActionType.URGE.name())
                .orElse(null);
        if (latestUrge == null) {
            return;
        }
        Date latest = latestUrge.getCreateTime();
        if (latest != null && latest.toInstant().isAfter(Instant.now().minus(URGE_COOLDOWN))) {
            throw new BusinessException(201, "24 小时内已催办过，请稍后再试");
        }
    }

    /** 处理审批前置（#302）：首条 SQL 锁 oa_process 主行，保证 InnoDB RR 读视图与全路径锁序。 */
    private Process lockApprovableProcess(SysUser user, ApprovalVo approvalVo) {
        if (user == null || !StringUtils.hasText(user.getUsername())
                || approvalVo == null || approvalVo.getProcessId() == null
                || !StringUtils.hasText(approvalVo.getTaskId())) {
            throw new BusinessException(ResultCodeEnum.FORBIDDEN);
        }
        Process process = processRepository.findByIdForUpdate(approvalVo.getProcessId()).orElse(null);
        if (process == null || !StringUtils.hasText(process.getProcessInstanceId())) {
            throw new BusinessException(ResultCodeEnum.FORBIDDEN);
        }
        return process;
    }

    /** 处理动作的成员资格门槛（引擎与加签两条路径各自的 id 语义都由 canAct 判定）。 */
    private void requireCurrentApprover(SysUser user, Process process, String taskId) {
        if (!membershipResolver.resolve(user, process).canAct(taskId)) {
            throw new BusinessException(ResultCodeEnum.FORBIDDEN);
        }
    }

    /**
     * 转办/加签的共有前置（#288/#302/#597）：首条 SQL 锁住 {@code oa_process} 主行，再校验审批存在且审批中、
     * 指定任务 ID 属于本审批当前任务、归操作人所有且未挂起。与 approve 的 403 族不同，这类办事动作沿用
     * 撤回/催办的 201 命名拒绝（校验先于写）。**按任务 ID 定位，不默认取第一项**（#597）：
     * 缺失、过期、他人或别的审批的任务一律拒绝，且校验先于写，其他任务及其处理人保持不变。
     */
    private ActionableHandler requireActionableHandler(
            SysUser user, Long processId, String taskId, String actionLabel) {
        if (user == null || user.getId() == null || processId == null) {
            throw new BusinessException(201, "只有当前处理人可以" + actionLabel);
        }
        Process process = processRepository.findByIdForUpdate(processId).orElse(null);
        if (process == null) {
            throw new BusinessException(201, "审批不存在");
        }
        if (!Integer.valueOf(1).equals(process.getStatus())
                || !StringUtils.hasText(process.getProcessInstanceId())) {
            throw new BusinessException(201, "只有审批中的审批可以" + actionLabel);
        }
        if (!StringUtils.hasText(taskId)) {
            throw new BusinessException(201, "待办任务标识不能为空");
        }
        ApprovalMembership membership = membershipResolver.resolve(user, process);
        if (membership.ownsActionableEngineTask(taskId)) {
            return new ActionableHandler(process, taskId);
        }
        if (membership.engineTaskIds().contains(taskId)) {
            throw new BusinessException(201, "加签处理中，暂不能" + actionLabel);
        }
        if (membership.isProcessEngineTask(taskId) || membership.signTaskIds().contains(taskId)) {
            throw new BusinessException(201, "只有当前处理人可以" + actionLabel);
        }
        throw new BusinessException(201, "待办任务不属于当前审批或已失效");
    }

    private record ActionableHandler(Process process, String engineTaskId) {
    }

    /** 转办目标的合法性（#288）：启用用户、不能本人、不能申请人；201 命名拒绝。 */
    private SysUser requireTransferTarget(SysUser actor, Process process, Long targetUserId) {
        if (targetUserId == null) {
            throw new BusinessException(201, "转办目标不能为空");
        }
        if (targetUserId.equals(actor.getId())) {
            throw new BusinessException(201, "不能转办给自己");
        }
        SysUser target = sysUserService.getById(targetUserId);
        return validateDelegateTarget(process, target, targetUserId, "转办", "转办目标");
    }

    /**
     * 会签节点的转办限制（#599）：禁止转给同节点其他会签人（含已通过/已移出组织的冻结名单成员），
     * 也禁止重复替代（目标在本节点已有待处理任务）。或签节点没有冻结名单，行为不变。
     * 校验先于写：201 的含义是确定未转办。
     */
    private void requireCountersignTransferAllowed(Process process, String engineTaskId, SysUser target) {
        ApprovalEngine.CountersignContext context =
                approvalEngine.countersignContext(process.getProcessInstanceId(), engineTaskId);
        if (context == null || context.roster().isEmpty()) {
            return;
        }
        String targetUsername = target.getUsername();
        if (context.roster().contains(targetUsername)) {
            throw new BusinessException(201, "不能转办给同节点其他会签人");
        }
        if (context.sameNodeAssignees().contains(targetUsername)) {
            throw new BusinessException(201, "该用户在本节点已有待处理任务，不能重复转办");
        }
    }

    private AddSignType requireAddSignType(Integer signType) {
        if (signType == null || (signType != 1 && signType != 2)) {
            throw new BusinessException(201, "加签类型只能为 1（前加签）或 2（后加签）");
        }
        return signType == 1 ? AddSignType.BEFORE : AddSignType.AFTER;
    }

    private static Set<Long> requireRequestedAddSignIds(SysUser actor, List<Long> assigneeIds) {
        // 人数上限已在 addSign 获锁前快失败校验，此处只校验非空、无 null 与不能本人。
        if (assigneeIds == null || assigneeIds.isEmpty()) {
            throw new BusinessException(201, "加签人不能为空");
        }
        Set<Long> requested = new LinkedHashSet<>();
        for (Long assigneeId : assigneeIds) {
            if (assigneeId == null) {
                throw new BusinessException(201, "加签人不能为空");
            }
            if (assigneeId.equals(actor.getId())) {
                throw new BusinessException(201, "不能加签给自己");
            }
            requested.add(assigneeId);
        }
        return requested;
    }

    private List<SysUser> requireAddSignTargets(Process process, Set<Long> requested) {
        Map<Long, SysUser> usersById = sysUserService.listByIds(requested).stream()
                .collect(Collectors.toMap(SysUser::getId, Function.identity(), (first, ignored) -> first));
        List<SysUser> targets = new ArrayList<>(requested.size());
        for (Long assigneeId : requested) {
            targets.add(validateDelegateTarget(process, usersById.get(assigneeId), assigneeId, "加签", "加签人"));
        }
        return targets;
    }

    private static SysUser validateDelegateTarget(
            Process process, SysUser target, Long targetUserId, String actionLabel, String targetLabel) {
        if (target == null || !Integer.valueOf(1).equals(target.getStatus())) {
            throw new BusinessException(201, targetLabel + "不存在或已停用");
        }
        if (targetUserId.equals(process.getUserId())) {
            throw new BusinessException(201, "不能" + actionLabel + "给申请人");
        }
        return target;
    }

    /** 同一引擎任务内的批次序号：历史最大批次 +1（前加签回到原处理人后可再来一批）。 */
    private int nextBatchNo(String engineTaskId) {
        List<ProcessAddSignTask> existing =
                addSignTaskRepository.listBatchNosByEngineTaskId(engineTaskId);
        return existing.stream()
                .map(ProcessAddSignTask::getBatchNo)
                .filter(java.util.Objects::nonNull)
                .mapToInt(Integer::intValue)
                .max()
                .orElse(0) + 1;
    }

    /**
     * 推进后的阻断解除（评审 5107757249，ADR 0100）：终态（通过/拒绝/撤回）清理整单全部阻断；
     * 非终态只解除本次完成的节点与当前新到达任务所在节点的 OPEN 阻断，其它并行路径上仍真实
     * 存在的阻断保持 OPEN。
     */
    private void resolveBlocksAfterAdvance(Process process,
                                           String completedNodeId,
                                           List<ApprovalEngine.CurrentTask> nextTasks) {
        if (!Integer.valueOf(1).equals(process.getStatus())) {
            blockRecorder.resolveForProcess(process.getId());
            return;
        }
        List<String> nodeIds = new ArrayList<>();
        if (StringUtils.hasText(completedNodeId)) {
            nodeIds.add(completedNodeId);
        }
        if (nextTasks != null) {
            for (ApprovalEngine.CurrentTask task : nextTasks) {
                if (task != null && StringUtils.hasText(task.nodeId())) {
                    nodeIds.add(task.nodeId());
                }
            }
        }
        blockRecorder.resolveForProcessNodes(process.getId(), nodeIds);
    }

    /** 等待文案回写（等待文案由 description 唯一拥有，ADR 0043）：按待处理名单投影重算。 */
    private void refreshWaitingDescription(Process process) {
        process.setDescription(ProcessStartSupport.waitingDescription(
                pendingWorklist.pendingHandlerNames(process)));
    }
}
