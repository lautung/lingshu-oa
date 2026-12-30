package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.model.process.ProcessTemplatePublishSchedule;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateDefRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplatePublishScheduleRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.vo.process.ProcessTemplatePublishScheduleRequest;
import com.lautung.lingshu.oa.vo.process.ProcessTemplatePublishScheduleVo;
import com.lautung.lingshu.oa.vo.process.PublishCheckVo;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;

/**
 * 审批模板预约发布（#604，审批二期 P5b）：发布人按 UTC+8 预约未发布版本，预约期间锁定该
 * 唯一未发布版本；取消后可编辑，修改后须重新完成校验、模拟与确认；到期由
 * {@link ProcessTemplatePublishScheduleRunner} 复验通过才切换当前生效版本，失败保留原
 * 生效版本、记录原因并后台提醒（模板列表/详情/编辑页展示），由管理员重新安排。
 */
@Service
public class ProcessTemplatePublishScheduleService {

    public static final String LOCK_EDIT_MESSAGE = "模板已预约发布，取消预约后才能修改";
    public static final String LOCK_PUBLISH_MESSAGE = "模板已预约发布，请先取消预约或等待到期发布";
    public static final String LOCK_PURPOSE_MESSAGE = "模板已预约发布，取消预约后才能修改用途";
    public static final String DUPLICATE_PENDING_MESSAGE = "模板已预约发布，请先取消原预约";
    public static final String NOT_PENDING_CANCEL_MESSAGE = "当前没有可取消的预约发布";
    public static final String PAST_TIME_MESSAGE = "预约发布时间必须晚于当前时间";
    public static final String RELEASE_NOTE_REQUIRED = "发布说明不能为空";
    public static final String RELEASE_NOTE_TOO_LONG = "发布说明过长";
    private static final int MAX_FAILURE_REASON_LENGTH = 500;

    private final OaProcessTemplateRepository templateRepository;
    private final OaProcessTemplateDefRepository templateDefRepository;
    private final OaProcessTemplatePublishScheduleRepository scheduleRepository;
    private final PublishCheckService publishCheckService;

    public ProcessTemplatePublishScheduleService(
            OaProcessTemplateRepository templateRepository,
            OaProcessTemplateDefRepository templateDefRepository,
            OaProcessTemplatePublishScheduleRepository scheduleRepository,
            PublishCheckService publishCheckService) {
        this.templateRepository = templateRepository;
        this.templateDefRepository = templateDefRepository;
        this.scheduleRepository = scheduleRepository;
        this.publishCheckService = publishCheckService;
    }

    /**
     * 预约发布一个未发布版本：按与立即发布同一套检查校验内容、模拟依据与警告确认，
     * 锁序 oa_process_template（版本行）→ oa_process_template_def（模板层）→ 预约行，
     * 与保存/发布/修订/取消共用同一全局顺序。
     */
    @Transactional(rollbackFor = Exception.class)
    public ProcessTemplatePublishScheduleVo schedule(Long versionId, ProcessTemplatePublishScheduleRequest request,
                                                      Long operatorId) {
        if (request == null || request.getScheduledAt() == null) {
            throw new BusinessException(201, "预约发布时间不能为空");
        }
        if (!request.getScheduledAt().isAfter(LocalDateTime.now())) {
            throw new BusinessException(201, PAST_TIME_MESSAGE);
        }
        String releaseNote = trimToNull(request.getReleaseNote());
        if (releaseNote == null) {
            throw new BusinessException(201, RELEASE_NOTE_REQUIRED);
        }
        if (releaseNote.length() > 500) {
            throw new BusinessException(201, RELEASE_NOTE_TOO_LONG);
        }
        if (request.getRevision() == null) {
            throw new BusinessException(201, ApprovalTemplateSupport.修订缺失);
        }
        ProcessTemplate template = templateRepository.findByIdForUpdate(versionId).orElse(null);
        if (template == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        if (!ApprovalTemplateSupport.canWrite(template.getStatus())) {
            throw new BusinessException(201, "已发布的审批模板不能预约发布");
        }
        int expectedRevision = template.getRevision() == null ? 0 : template.getRevision();
        if (!Objects.equals(request.getRevision(), expectedRevision)) {
            throw new BusinessException(201, ApprovalTemplateSupport.修订冲突);
        }
        ProcessTemplateDef def = lockDef(template);
        if (def == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        if (ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose())) {
            throw new BusinessException(201, "请先确认模板用途，再发布");
        }
        if (ApprovalTemplateSupport.isBusinessPurpose(def.getPurpose())
                && !StringUtils.hasText(def.getBusinessType())) {
            throw new BusinessException(201, "业务单据审批必须指定业务类型");
        }
        if (scheduleRepository.findPendingByVersionIdForUpdate(versionId).isPresent()) {
            throw new BusinessException(201, DUPLICATE_PENDING_MESSAGE);
        }
        // 预约时按立即发布同一套检查校验：可视化版本须有与当前内容一致的有效成功模拟、
        // 无阻断项且确认全部风险警告；上传版本沿用独立发布校验。
        PublishCheckVo check = publishCheckService.check(template, def);
        publishCheckService.assertPublishable(check, request.getConfirmedWarnings());

        ProcessTemplatePublishSchedule schedule = new ProcessTemplatePublishSchedule();
        schedule.setTemplateId(template.getTemplateId());
        schedule.setProcessTemplateId(template.getId());
        schedule.setScheduledAt(request.getScheduledAt());
        schedule.setStatus(ProcessTemplatePublishSchedule.STATUS_PENDING);
        schedule.setOperatorId(operatorId);
        schedule.setRevision(expectedRevision);
        schedule.setConfirmedWarnings(
                PublishCheckService.confirmedWarningsJson(request.getConfirmedWarnings()));
        schedule.setReleaseNote(releaseNote);
        try {
            scheduleRepository.save(schedule);
        } catch (DataIntegrityViolationException duplicatePending) {
            // active_slot 唯一索引兜底并发预约：同一版本数据库层最多只留一条待执行预约。
            throw new BusinessException(201, DUPLICATE_PENDING_MESSAGE);
        }
        return ProcessTemplatePublishScheduleVo.of(schedule);
    }

    /**
     * 取消待执行预约：解除未发布版本锁定，取消后到期扫描不再执行。锁序与发布/预约一致
     * （版本行 → 模板层 → 预约行），不依赖获锁前的非锁读。
     */
    @Transactional(rollbackFor = Exception.class)
    public ProcessTemplatePublishScheduleVo cancel(Long versionId) {
        ProcessTemplate template = templateRepository.findByIdForUpdate(versionId).orElse(null);
        if (template == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        lockDef(template);
        ProcessTemplatePublishSchedule pending = scheduleRepository
                .findPendingByVersionIdForUpdate(versionId).orElse(null);
        if (pending == null || !scheduleRepository.markCancelled(pending.getId())) {
            throw new BusinessException(201, NOT_PENDING_CANCEL_MESSAGE);
        }
        pending.setStatus(ProcessTemplatePublishSchedule.STATUS_CANCELLED);
        return ProcessTemplatePublishScheduleVo.of(pending);
    }

    /** 某版本最近一条预约（含已执行/失败/取消，后台提醒与历史展示）。 */
    public ProcessTemplatePublishScheduleVo latestForVersion(Long versionId) {
        return ProcessTemplatePublishScheduleVo.of(
                scheduleRepository.findLatestByVersionId(versionId).orElse(null));
    }

    /** 一批版本最近一条预约的投影（列表/模板详情批量装配）。 */
    public Map<Long, ProcessTemplatePublishScheduleVo> latestForVersions(Collection<Long> versionIds) {
        Map<Long, ProcessTemplatePublishSchedule> rows = scheduleRepository
                .findLatestByVersionIds(versionIds);
        java.util.Map<Long, ProcessTemplatePublishScheduleVo> result = new java.util.LinkedHashMap<>();
        rows.forEach((versionId, row) -> result.put(versionId, ProcessTemplatePublishScheduleVo.of(row)));
        return result;
    }

    /** 一批版本最近一条预约（实体，模板列表/详情装配用）。 */
    public Map<Long, ProcessTemplatePublishSchedule> latestRowsForVersions(Collection<Long> versionIds) {
        return scheduleRepository.findLatestByVersionIds(versionIds);
    }

    /** 版本是否被待执行预约锁定（模板服务写路径共用同一判定）。 */
    public boolean isLocked(Long versionId) {
        return scheduleRepository.findPendingByVersionId(versionId).isPresent();
    }

    /** 模板层是否存在待执行预约（用途变更锁定判定）。 */
    public boolean isTemplateLocked(Long templateId) {
        return scheduleRepository.existsPendingByTemplateId(templateId);
    }

    private ProcessTemplateDef lockDef(ProcessTemplate template) {
        if (template == null || template.getTemplateId() == null) return null;
        return templateDefRepository.findByIdForUpdate(template.getTemplateId()).orElse(null);
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static String truncateReason(String reason) {
        if (reason == null) return null;
        String text = reason.trim();
        if (text.isEmpty()) return null;
        return text.length() > MAX_FAILURE_REASON_LENGTH
                ? text.substring(0, MAX_FAILURE_REASON_LENGTH) : text;
    }
}
