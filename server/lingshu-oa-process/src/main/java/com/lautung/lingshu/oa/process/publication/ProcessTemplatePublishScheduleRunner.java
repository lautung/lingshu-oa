package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplatePublishSchedule;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateDefRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplatePublishScheduleRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 预约发布到期扫描与执行（#604，审批二期 P5b）：复用 Spring 调度，多个实例同时扫描同一
 * 到期预约时靠数据库行锁 + 状态条件更新保证只切换一次：
 *
 * <ol>
 *   <li>扫描到期待执行预约（普通读，不加锁），逐条在独立事务内处理；</li>
 *   <li>事务内按全局锁序锁定版本行（{@code oa_process_template}）→ 模板层行
 *       （{@code oa_process_template_def}）→ 预约行，再复核仍为 PENDING 且已到期；</li>
 *   <li>调用与立即发布同一套校验的 {@code publishScheduled}（修订、用途、发布检查、模拟依据、
 *       风险警告确认、发布说明），到期复验通过才切换当前生效版本；</li>
 *   <li>同事务内条件更新预约状态为 EXECUTED；条件更新返回 false 则整体回滚，确保不重复切换；</li>
 *   <li>复验或切换失败时事务回滚，另起事务按同一锁序锁定版本行与预约行，条件更新为 FAILED
 *       并记录失败原因（保留原生效版本，后台模板列表/详情展示提醒），由管理员重新安排。</li>
 * </ol>
 */
@Service
public class ProcessTemplatePublishScheduleRunner {

    private static final Logger log = LoggerFactory.getLogger(ProcessTemplatePublishScheduleRunner.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String UNEXPECTED_FAILURE = "预约发布执行失败，请重试";

    private final OaProcessTemplatePublishScheduleRepository scheduleRepository;
    private final OaProcessTemplateRepository templateRepository;
    private final OaProcessTemplateDefRepository templateDefRepository;
    private final OaProcessTemplateService templateService;
    private final TransactionTemplate transactionTemplate;

    public ProcessTemplatePublishScheduleRunner(
            OaProcessTemplatePublishScheduleRepository scheduleRepository,
            OaProcessTemplateRepository templateRepository,
            OaProcessTemplateDefRepository templateDefRepository,
            OaProcessTemplateService templateService,
            PlatformTransactionManager transactionManager) {
        this.scheduleRepository = scheduleRepository;
        this.templateRepository = templateRepository;
        this.templateDefRepository = templateDefRepository;
        this.templateService = templateService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(
            fixedDelayString = "${lingshu.oa.process.publish-schedule.interval-ms:30000}",
            initialDelayString = "${lingshu.oa.process.publish-schedule.interval-ms:30000}")
    public void runDueSchedules() {
        try {
            executeDue(LocalDateTime.now());
        } catch (RuntimeException failure) {
            log.warn("Unable to scan scheduled template publications", failure);
        }
    }

    /**
     * 执行所有到期（{@code scheduledAt <= now}）的待执行预约，返回成功切换的数量。
     * 测试可直接传入固定业务时刻，不依赖调度线程。
     */
    public int executeDue(LocalDateTime now) {
        if (now == null) return 0;
        List<ProcessTemplatePublishSchedule> due = scheduleRepository.listDuePending(now);
        int executed = 0;
        for (ProcessTemplatePublishSchedule row : due) {
            if (row == null || row.getId() == null) continue;
            try {
                if (executeOne(row.getId(), row.getProcessTemplateId(), now)) {
                    executed++;
                }
            } catch (BusinessException rejected) {
                log.warn("Scheduled template publication rejected id={} reason={}",
                        row.getId(), rejected.getMessage());
                markFailed(row.getId(), row.getProcessTemplateId(), now, rejected.getMessage());
            } catch (RuntimeException failure) {
                log.warn("Scheduled template publication failed id={}", row.getId(), failure);
                markFailed(row.getId(), row.getProcessTemplateId(), now, UNEXPECTED_FAILURE);
            }
        }
        return executed;
    }

    /** 单条预约的到期执行事务；返回 true 表示本次切换成功。 */
    private boolean executeOne(Long scheduleId, Long versionId, LocalDateTime now) {
        Boolean executed = transactionTemplate.execute(status -> {
            // 获锁前无非锁读：事务内第一条 DB 查询即版本行 FOR UPDATE（与保存/发布/取消同一锁序）。
            ProcessTemplate template = templateRepository.findByIdForUpdate(versionId).orElse(null);
            if (template == null) {
                throw new BusinessException(201, "审批模板不存在");
            }
            if (template.getTemplateId() != null) {
                templateDefRepository.findByIdForUpdate(template.getTemplateId());
            }
            ProcessTemplatePublishSchedule schedule = scheduleRepository
                    .findByIdForUpdate(scheduleId).orElse(null);
            if (schedule == null
                    || !ProcessTemplatePublishSchedule.STATUS_PENDING.equals(schedule.getStatus())) {
                return false;
            }
            if (schedule.getScheduledAt() == null || schedule.getScheduledAt().isAfter(now)) {
                return false;
            }
            if (!ApprovalTemplateSupport.canWrite(template.getStatus())) {
                throw new BusinessException(201, "已发布的审批模板不能再发布");
            }
            templateService.publishScheduled(
                    versionId,
                    schedule.getRevision(),
                    confirmedWarnings(schedule.getConfirmedWarnings()),
                    schedule.getOperatorId(),
                    schedule.getReleaseNote());
            if (!scheduleRepository.markExecuted(scheduleId, now)) {
                // 条件更新未命中说明预约状态已被并发改变：整体回滚，绝不重复切换。
                throw new BusinessException(201, "预约发布状态已变化");
            }
            return true;
        });
        return Boolean.TRUE.equals(executed);
    }

    /** 失败记录事务：保留原生效版本，按同一锁序锁定版本行与预约行后条件更新为 FAILED。 */
    private void markFailed(Long scheduleId, Long versionId, LocalDateTime now, String reason) {
        try {
            transactionTemplate.executeWithoutResult(status -> {
                if (versionId != null) {
                    templateRepository.findByIdForUpdate(versionId);
                }
                ProcessTemplatePublishSchedule schedule = scheduleRepository
                        .findByIdForUpdate(scheduleId).orElse(null);
                if (schedule == null
                        || !ProcessTemplatePublishSchedule.STATUS_PENDING.equals(schedule.getStatus())) {
                    return;
                }
                scheduleRepository.markFailed(scheduleId, now,
                        ProcessTemplatePublishScheduleService.truncateReason(reason));
            });
        } catch (RuntimeException failure) {
            log.warn("Unable to record scheduled template publication failure id={}", scheduleId, failure);
        }
    }

    private static List<String> confirmedWarnings(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            JsonNode node = MAPPER.readTree(json);
            if (node == null || !node.isArray()) return List.of();
            List<String> codes = new ArrayList<>();
            for (JsonNode item : node) {
                if (item != null && item.isString() && !item.asString().isBlank()) {
                    codes.add(item.asString());
                }
            }
            return codes;
        } catch (RuntimeException unparsable) {
            return List.of();
        }
    }
}
