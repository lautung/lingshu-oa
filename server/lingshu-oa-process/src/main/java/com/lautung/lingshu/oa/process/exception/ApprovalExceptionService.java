package com.lautung.lingshu.oa.process.exception;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessAddSignTask;
import com.lautung.lingshu.oa.model.process.ProcessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport;
import com.lautung.lingshu.oa.process.approval.ApprovalEngine;
import com.lautung.lingshu.oa.process.approval.ApprovalWriter;
import com.lautung.lingshu.oa.process.cc.CarbonCopyRecipient;
import com.lautung.lingshu.oa.process.cc.CarbonCopyService;
import com.lautung.lingshu.oa.process.repository.OaProcessAddSignTaskRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessExceptionRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRecordRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.process.ApprovalExceptionReassignRequest;
import com.lautung.lingshu.oa.vo.process.ApprovalExceptionVo;
import com.lautung.lingshu.oa.vo.process.ApprovalReassignRecordVo;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 审批异常清单读服务（#602，P4b）：按操作者数据范围汇总
 * <ul>
 *   <li>在途审批里可核实的任务处理人异常（账号停用/人员不存在/候选人均不可用）；</li>
 *   <li>无人可审阻断记录（发起阶段或中途阶段节点未建任务，含 #601 备用审批人失效）。</li>
 * </ul>
 * 默认不返回审批正文与附件；数据范围按申请人部门/本人行过滤，空集得零行。
 */
@Service
public class ApprovalExceptionService {

    public static final String TYPE_HANDLER_DISABLED = VerifiableHandlerAnomaly.TYPE_HANDLER_DISABLED;
    public static final String TYPE_HANDLER_MISSING = VerifiableHandlerAnomaly.TYPE_HANDLER_MISSING;
    public static final String TYPE_HANDLER_UNAVAILABLE = VerifiableHandlerAnomaly.TYPE_HANDLER_UNAVAILABLE;
    public static final String TYPE_NO_APPROVER_BLOCKED = "NO_APPROVER_BLOCKED";

    public static final String PHASE_TASK = "TASK";
    public static final String TASK_KIND_ENGINE = "ENGINE";
    public static final String TASK_KIND_ADD_SIGN = "ADD_SIGN";

    /** 异常清单分页装配批大小（评审 OCR2 S7）：与 PageWindow.MAX_LIMIT 一致，所有 IN 查询按页分批。 */
    private static final int SCAN_PAGE_SIZE = (int) PageWindow.MAX_LIMIT;

    private final OaProcessRepository processRepository;
    private final OaProcessExceptionRepository exceptionRepository;
    private final OaProcessTemplateRepository templateRepository;
    private final OaProcessAddSignTaskRepository addSignTaskRepository;
    private final ApprovalEngine approvalEngine;
    private final SysUserService sysUserService;
    private final DataScopeProvider dataScopeProvider;
    private final ApprovalWriter approvalWriter;
    private final CarbonCopyService carbonCopyService;
    private final OaProcessRecordRepository processRecordRepository;

    public ApprovalExceptionService(
            OaProcessRepository processRepository,
            OaProcessExceptionRepository exceptionRepository,
            OaProcessTemplateRepository templateRepository,
            OaProcessAddSignTaskRepository addSignTaskRepository,
            ApprovalEngine approvalEngine,
            SysUserService sysUserService,
            DataScopeProvider dataScopeProvider,
            ApprovalWriter approvalWriter,
            CarbonCopyService carbonCopyService,
            OaProcessRecordRepository processRecordRepository) {
        this.processRepository = processRepository;
        this.exceptionRepository = exceptionRepository;
        this.templateRepository = templateRepository;
        this.addSignTaskRepository = addSignTaskRepository;
        this.approvalEngine = approvalEngine;
        this.sysUserService = sysUserService;
        this.dataScopeProvider = dataScopeProvider;
        this.approvalWriter = approvalWriter;
        this.carbonCopyService = carbonCopyService;
        this.processRecordRepository = processRecordRepository;
    }

    /** 异常清单分页：按数据范围过滤、按发生时间倒序（同刻按审批/行 id 倒序保证翻页稳定）。 */
    public IPage<ApprovalExceptionVo> list(Page<ApprovalExceptionVo> page, SysUser actor) {
        DataScope scope = dataScopeProvider.resolve(actor == null ? null : actor.getId());
        List<ApprovalExceptionVo> rows = new ArrayList<>();
        rows.addAll(inProgressTaskRows(scope));
        rows.addAll(blockedRows(scope));
        rows.sort(Comparator
                .comparing(ApprovalExceptionVo::getOccurredAt,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(ApprovalExceptionVo::getProcessId,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(ApprovalExceptionVo::getTaskId,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(ApprovalExceptionVo::getId,
                        Comparator.nullsLast(Comparator.reverseOrder())));
        return slice(page, rows);
    }

    /**
     * 受限改派（#602）：先核验审批在操作者数据范围内，再交给写路径做锁定、异常核验与留痕。
     */
    public void reassign(SysUser actor, ApprovalExceptionReassignRequest request) {
        if (request == null || request.getProcessId() == null) {
            throw new BusinessException(201, "审批不存在");
        }
        requireScopedProcess(actor, request.getProcessId(), "无权处理该审批异常");
        approvalWriter.reassignException(actor, request);
    }

    /**
     * 改派目标候选（#602，评审 5107757280）：在数据范围内的审批启用用户，SQL 侧先排除申请人、
     * 操作者与当前可核实异常的原处理人，再按可选 keyword（姓名/用户名不区分大小写子串）过滤并 LIMIT，
     * 与 ApprovalWriter 的目标校验保持同一口径。
     */
    public List<CarbonCopyRecipient> targets(SysUser actor, Long processId) {
        return targets(actor, processId, null);
    }

    /** 支持远程搜索关键字的改派目标候选（keyword 为空时与旧行为一致，仅先排除再 LIMIT）。 */
    public List<CarbonCopyRecipient> targets(SysUser actor, Long processId, String keyword) {
        Process process = requireScopedProcess(actor, processId, "无权查看该审批异常");
        Set<Long> excludedIds = verifiableHandlerUserIds(process);
        if (process.getUserId() != null) {
            excludedIds.add(process.getUserId());
        }
        if (actor != null && actor.getId() != null) {
            excludedIds.add(actor.getId());
        }
        // 同一审批上已有未决加签任务的处理人不能再作为改派目标（评审 OCR2 S1）：
        // 或签节点没有会签名单可挡，重复改派会让两条加签行归同一人。
        List<ProcessAddSignTask> pendingSignTasks =
                addSignTaskRepository.listByProcessAndStatus(process.getId(), "PENDING");
        if (pendingSignTasks != null) {
            for (ProcessAddSignTask signTask : pendingSignTasks) {
                if (signTask != null && signTask.getAssigneeId() != null) {
                    excludedIds.add(signTask.getAssigneeId());
                }
            }
        }
        return carbonCopyService.findRecipientsExcluding(
                excludedIds, keyword, PageWindow.MAX_LIMIT);
    }

    /** 当前审批上处于可核实异常的原处理人 id 集合（与受限改派校验共用同一判定）。 */
    private Set<Long> verifiableHandlerUserIds(Process process) {
        Set<Long> ids = new HashSet<>();
        List<ApprovalEngine.CurrentTask> tasks = StringUtils.hasText(process.getProcessInstanceId())
                ? approvalEngine.currentTasks(process.getProcessInstanceId())
                : List.of();
        Set<String> usernames = new HashSet<>();
        for (ApprovalEngine.CurrentTask task : tasks) {
            if (task == null) {
                continue;
            }
            if (StringUtils.hasText(task.assignee())) {
                usernames.add(task.assignee());
            }
            if (task.candidates() != null) {
                usernames.addAll(task.candidates());
            }
        }
        Map<String, SysUser> usersByUsername = loadUsersByUsernames(usernames);
        for (ApprovalEngine.CurrentTask task : tasks) {
            if (task == null) {
                continue;
            }
            VerifiableHandlerAnomaly anomaly =
                    VerifiableHandlerAnomaly.ofEngineTask(task, usersByUsername::get);
            if (anomaly != null && anomaly.userId() != null) {
                ids.add(anomaly.userId());
            }
        }
        List<ProcessAddSignTask> signTasks =
                addSignTaskRepository.listByProcessAndStatus(process.getId(), "PENDING");
        if (signTasks != null && !signTasks.isEmpty()) {
            Set<Long> assigneeIds = signTasks.stream()
                    .filter(Objects::nonNull)
                    .map(ProcessAddSignTask::getAssigneeId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            Map<Long, SysUser> usersById = loadUsersByIds(assigneeIds);
            for (ProcessAddSignTask signTask : signTasks) {
                if (signTask == null) {
                    continue;
                }
                VerifiableHandlerAnomaly anomaly = VerifiableHandlerAnomaly.ofSignTask(
                        signTask.getAssigneeId(), usersById.get(signTask.getAssigneeId()));
                if (anomaly != null && anomaly.userId() != null) {
                    ids.add(anomaly.userId());
                }
            }
        }
        return ids;
    }

    /** 改派留痕分页（#602，评审 5107757272）：SQL 侧数据范围过滤与分页，只回查当前页字段。 */
    public IPage<ApprovalReassignRecordVo> reassignments(Page<ApprovalReassignRecordVo> page, SysUser actor) {
        DataScope scope = dataScopeProvider.resolve(actor == null ? null : actor.getId());
        return processRecordRepository.pageReassignRecords(
                page, ProcessApprovalSupport.ApprovalActionType.REASSIGN.name(), scope);
    }

    private Process requireScopedProcess(SysUser actor, Long processId, String deniedMessage) {
        if (processId == null) {
            throw new BusinessException(201, "审批不存在");
        }
        Process process = processRepository.getById(processId);
        if (process == null) {
            throw new BusinessException(201, "审批不存在");
        }
        DataScope scope = dataScopeProvider.resolve(actor == null ? null : actor.getId());
        SysUser applicant = sysUserService.getById(process.getUserId());
        if (!withinScope(process.getUserId(), applicant, scope)) {
            throw new BusinessException(201, deniedMessage);
        }
        return process;
    }

    private List<ApprovalExceptionVo> inProgressTaskRows(DataScope scope) {
        // 评审 OCR2 S7：在途审批按 id 游标分页扫描（轻量列 + 每页批量装配），避免每次翻页全量
        // 加载范围内审批的大字段与无界 IN；异常行仍按 occurredAt 合并排序后分页。
        List<ApprovalExceptionVo> rows = new ArrayList<>();
        Long afterId = null;
        while (true) {
            List<Process> page = processRepository.listInProgressInScope(scope, afterId, SCAN_PAGE_SIZE);
            if (page == null || page.isEmpty()) {
                break;
            }
            rows.addAll(inProgressTaskRowsForPage(page));
            if (page.size() < SCAN_PAGE_SIZE) {
                break;
            }
            Long nextAfter = page.stream()
                    .map(Process::getId)
                    .filter(Objects::nonNull)
                    .min(Long::compareTo)
                    .orElse(null);
            if (nextAfter == null || nextAfter.equals(afterId)) {
                break;
            }
            afterId = nextAfter;
        }
        return rows;
    }

    private List<ApprovalExceptionVo> inProgressTaskRowsForPage(List<Process> scoped) {
        // 评审 5107757262：数据范围在 SQL 侧下推，只取范围内在途审批；引擎任务与加签行按流程集合
        // 批量回读后分组装配，不再全系统扫描后逐条查库再内存过滤。
        if (scoped == null || scoped.isEmpty()) {
            return List.of();
        }
        Set<Long> scopedProcessIds = scoped.stream()
                .map(Process::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> instanceIds = scoped.stream()
                .map(Process::getProcessInstanceId)
                .filter(StringUtils::hasText)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, List<ApprovalEngine.CurrentTask>> tasksByInstance =
                instanceIds.isEmpty() ? Map.of()
                        : approvalEngine.currentTasksByProcessInstanceIds(instanceIds);
        Map<Long, List<ApprovalEngine.CurrentTask>> tasksByProcess = new LinkedHashMap<>();
        Map<Long, List<ProcessAddSignTask>> signTasksByProcess = new LinkedHashMap<>();
        Set<Long> allUserIds = scoped.stream()
                .map(Process::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));
        Set<String> usernames = new HashSet<>();
        for (Process process : scoped) {
            List<ApprovalEngine.CurrentTask> tasks =
                    StringUtils.hasText(process.getProcessInstanceId())
                            ? tasksByInstance.getOrDefault(process.getProcessInstanceId(), List.of())
                            : List.of();
            tasksByProcess.put(process.getId(), tasks);
            for (ApprovalEngine.CurrentTask task : tasks) {
                if (task == null) {
                    continue;
                }
                if (StringUtils.hasText(task.assignee())) {
                    usernames.add(task.assignee());
                }
                if (task.candidates() != null) {
                    usernames.addAll(task.candidates());
                }
            }
        }
        List<ProcessAddSignTask> signTasks = addSignTaskRepository.listByProcessIdsAndStatus(
                scopedProcessIds, "PENDING");
        if (signTasks != null) {
            for (ProcessAddSignTask signTask : signTasks) {
                if (signTask == null || signTask.getProcessId() == null) {
                    continue;
                }
                signTasksByProcess
                        .computeIfAbsent(signTask.getProcessId(), key -> new ArrayList<>())
                        .add(signTask);
                if (signTask.getAssigneeId() != null) {
                    allUserIds.add(signTask.getAssigneeId());
                }
            }
        }

        Map<Long, SysUser> usersById = loadUsersByIds(allUserIds);
        Map<String, SysUser> usersByUsername = loadUsersByUsernames(usernames);
        Map<Long, String> templateNames = templateNames(scoped.stream()
                .map(Process::getProcessTemplateId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));

        List<ApprovalExceptionVo> rows = new ArrayList<>();
        for (Process process : scoped) {
            SysUser applicant = usersById.get(process.getUserId());
            List<ApprovalEngine.CurrentTask> tasks = tasksByProcess.getOrDefault(process.getId(), List.of());
            Map<String, String> engineTaskNames = new HashMap<>();
            for (ApprovalEngine.CurrentTask task : tasks) {
                if (task != null && StringUtils.hasText(task.taskId()) && StringUtils.hasText(task.name())) {
                    engineTaskNames.putIfAbsent(task.taskId(), task.name());
                }
            }
            for (ApprovalEngine.CurrentTask task : tasks) {
                if (task == null || !StringUtils.hasText(task.taskId())) {
                    continue;
                }
                VerifiableHandlerAnomaly issue =
                        VerifiableHandlerAnomaly.ofEngineTask(task, usersByUsername::get);
                if (issue == null) {
                    continue;
                }
                ApprovalExceptionVo row = baseRow(process, applicant, templateNames);
                row.setExceptionType(issue.type());
                row.setPhase(PHASE_TASK);
                row.setTaskId(task.taskId());
                row.setTaskKind(TASK_KIND_ENGINE);
                row.setNodeName(task.name());
                applyIssue(row, issue);
                row.setReassignable(Boolean.TRUE);
                row.setOccurredAt(process.getUpdateTime() != null
                        ? process.getUpdateTime() : process.getCreateTime());
                rows.add(row);
            }
            for (ProcessAddSignTask signTask : signTasksByProcess.getOrDefault(process.getId(), List.of())) {
                if (signTask == null || signTask.getId() == null) {
                    continue;
                }
                VerifiableHandlerAnomaly issue = VerifiableHandlerAnomaly.ofSignTask(
                        signTask.getAssigneeId(), usersById.get(signTask.getAssigneeId()));
                if (issue == null) {
                    continue;
                }
                ApprovalExceptionVo row = baseRow(process, applicant, templateNames);
                row.setExceptionType(issue.type());
                row.setPhase(PHASE_TASK);
                row.setTaskId(ProcessApprovalSupport.signTaskId(signTask.getId()));
                row.setTaskKind(TASK_KIND_ADD_SIGN);
                row.setNodeId(null);
                row.setNodeName(engineTaskNames.get(signTask.getEngineTaskId()));
                applyIssue(row, issue);
                row.setReassignable(Boolean.TRUE);
                row.setOccurredAt(signTask.getUpdateTime() != null
                        ? signTask.getUpdateTime() : signTask.getCreateTime());
                rows.add(row);
            }
        }
        return rows;
    }

    private List<ApprovalExceptionVo> blockedRows(DataScope scope) {
        List<ApprovalExceptionVo> rows = new ArrayList<>();
        Long afterId = null;
        while (true) {
            List<ProcessException> open = exceptionRepository.listOpenAfter(afterId, SCAN_PAGE_SIZE);
            if (open == null || open.isEmpty()) {
                break;
            }
            rows.addAll(blockedRowsForPage(open, scope));
            if (open.size() < SCAN_PAGE_SIZE) {
                break;
            }
            Long nextAfter = open.stream()
                    .map(ProcessException::getId)
                    .filter(Objects::nonNull)
                    .min(Long::compareTo)
                    .orElse(null);
            if (nextAfter == null || nextAfter.equals(afterId)) {
                break;
            }
            afterId = nextAfter;
        }
        return rows;
    }

    private List<ApprovalExceptionVo> blockedRowsForPage(List<ProcessException> open, DataScope scope) {
        if (open == null || open.isEmpty()) {
            return List.of();
        }
        Set<Long> processIds = open.stream()
                .map(ProcessException::getProcessId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, Process> processesById = processIds.isEmpty()
                ? Map.of()
                : processRepository.listByIds(processIds).stream()
                        .filter(Objects::nonNull)
                        .collect(Collectors.toMap(Process::getId, Function.identity(), (first, ignored) -> first));

        Set<Long> applicantIds = new HashSet<>();
        Set<Long> templateIds = new HashSet<>();
        for (ProcessException row : open) {
            Process process = row.getProcessId() == null ? null : processesById.get(row.getProcessId());
            Long applicantId = row.getApplicantId() != null
                    ? row.getApplicantId() : (process == null ? null : process.getUserId());
            if (applicantId != null) {
                applicantIds.add(applicantId);
            }
            Long templateId = row.getProcessTemplateId() != null
                    ? row.getProcessTemplateId() : (process == null ? null : process.getProcessTemplateId());
            if (templateId != null) {
                templateIds.add(templateId);
            }
        }
        Map<Long, SysUser> applicants = loadUsersByIds(applicantIds);
        Map<Long, String> templateNames = templateNames(templateIds);

        List<ApprovalExceptionVo> rows = new ArrayList<>();
        for (ProcessException blocked : open) {
            Process process = blocked.getProcessId() == null ? null : processesById.get(blocked.getProcessId());
            if (blocked.getProcessId() != null
                    && (process == null || !Integer.valueOf(1).equals(process.getStatus()))) {
                continue;
            }
            Long applicantId = blocked.getApplicantId() != null
                    ? blocked.getApplicantId() : (process == null ? null : process.getUserId());
            SysUser applicant = applicantId == null ? null : applicants.get(applicantId);
            if (!withinScope(applicantId, applicant, scope)) {
                continue;
            }
            Long templateId = blocked.getProcessTemplateId() != null
                    ? blocked.getProcessTemplateId()
                    : (process == null ? null : process.getProcessTemplateId());
            ApprovalExceptionVo vo = new ApprovalExceptionVo();
            vo.setId(blocked.getId());
            vo.setProcessId(blocked.getProcessId());
            if (process != null) {
                vo.setProcessCode(process.getProcessCode());
                vo.setTitle(process.getTitle());
            }
            vo.setApplicantId(applicantId);
            vo.setApplicantName(applicant == null ? null : displayName(applicant));
            vo.setProcessTemplateId(templateId);
            vo.setProcessTemplateName(templateId == null ? null : templateNames.get(templateId));
            vo.setExceptionType(TYPE_NO_APPROVER_BLOCKED);
            vo.setPhase(blocked.getPhase());
            vo.setNodeId(blocked.getNodeId());
            vo.setNodeName(blocked.getNodeName());
            vo.setReason(blocked.getReason());
            vo.setReassignable(Boolean.FALSE);
            vo.setOccurredAt(blocked.getUpdateTime() != null
                    ? blocked.getUpdateTime() : blocked.getCreateTime());
            rows.add(vo);
        }
        return rows;
    }

    private ApprovalExceptionVo baseRow(Process process, SysUser applicant, Map<Long, String> templateNames) {
        ApprovalExceptionVo row = new ApprovalExceptionVo();
        row.setProcessId(process.getId());
        row.setProcessCode(process.getProcessCode());
        row.setTitle(process.getTitle());
        row.setApplicantId(process.getUserId());
        row.setApplicantName(applicant == null ? null : displayName(applicant));
        row.setProcessTemplateId(process.getProcessTemplateId());
        row.setProcessTemplateName(process.getProcessTemplateId() == null
                ? null : templateNames.get(process.getProcessTemplateId()));
        return row;
    }

    private static void applyIssue(ApprovalExceptionVo row, VerifiableHandlerAnomaly issue) {
        row.setHandlerUserId(issue.userId());
        row.setHandlerUsername(issue.username());
        row.setHandlerName(issue.displayName());
        row.setReason(issue.reason());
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

    private Map<Long, SysUser> loadUsersByIds(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        List<Long> distinct = ids.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, SysUser> result = new HashMap<>();
        for (int start = 0; start < distinct.size(); start += SCAN_PAGE_SIZE) {
            int end = Math.min(distinct.size(), start + SCAN_PAGE_SIZE);
            List<SysUser> users = sysUserService.listByIds(new ArrayList<>(distinct.subList(start, end)));
            if (users != null) {
                for (SysUser user : users) {
                    if (user != null && user.getId() != null) {
                        result.putIfAbsent(user.getId(), user);
                    }
                }
            }
        }
        return result;
    }

    private Map<String, SysUser> loadUsersByUsernames(Set<String> usernames) {
        if (usernames == null || usernames.isEmpty()) {
            return Map.of();
        }
        List<String> distinct = usernames.stream()
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        Map<String, SysUser> result = new HashMap<>();
        for (int start = 0; start < distinct.size(); start += SCAN_PAGE_SIZE) {
            int end = Math.min(distinct.size(), start + SCAN_PAGE_SIZE);
            List<SysUser> users = sysUserService.listByUsernames(
                    new ArrayList<>(distinct.subList(start, end)));
            if (users != null) {
                for (SysUser user : users) {
                    if (user != null && StringUtils.hasText(user.getUsername())) {
                        result.putIfAbsent(user.getUsername(), user);
                    }
                }
            }
        }
        return result;
    }

    private Map<Long, String> templateNames(Set<Long> templateIds) {
        if (templateIds == null || templateIds.isEmpty()) {
            return Map.of();
        }
        List<Long> distinct = templateIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, String> names = new HashMap<>();
        for (int start = 0; start < distinct.size(); start += SCAN_PAGE_SIZE) {
            int end = Math.min(distinct.size(), start + SCAN_PAGE_SIZE);
            List<ProcessTemplate> templates = templateRepository.listByIds(
                    new ArrayList<>(distinct.subList(start, end)));
            if (templates != null) {
                for (ProcessTemplate template : templates) {
                    if (template != null && template.getId() != null) {
                        names.putIfAbsent(template.getId(), template.getName());
                    }
                }
            }
        }
        return names;
    }

    static boolean withinScope(Long userId, SysUser user, DataScope scope) {
        if (scope == null) {
            return false;
        }
        if (scope.isUnrestricted()) {
            return true;
        }
        if (scope.getSelfUserId() != null && scope.getSelfUserId().equals(userId)) {
            return true;
        }
        return user != null
                && user.getDeptId() != null
                && scope.getDeptIds().contains(user.getDeptId());
    }

    private static <T> IPage<T> slice(Page<T> page, List<T> rows) {
        long offset = PageWindow.offset(page);
        int size = (int) Math.max(0L, Math.min(page.getSize(), Integer.MAX_VALUE));
        int from = (int) Math.min(offset, rows.size());
        int to = (int) Math.min(rows.size(), from + size);
        Page<T> result = new Page<>(page.getCurrent(), page.getSize(), rows.size());
        result.setRecords(new ArrayList<>(rows.subList(from, to)));
        return result;
    }

}
