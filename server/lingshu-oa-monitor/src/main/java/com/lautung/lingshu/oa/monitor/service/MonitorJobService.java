package com.lautung.lingshu.oa.monitor.service;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.monitor.SysJob;
import com.lautung.lingshu.oa.model.monitor.SysJobLog;
import com.lautung.lingshu.oa.monitor.repository.SysJobLogRepository;
import com.lautung.lingshu.oa.monitor.repository.SysJobRepository;
import com.lautung.lingshu.oa.vo.monitor.MonitorJobVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 定时任务面的读与编辑（ADR 0060，#238）：列表行含可用性与最近一次执行摘要；
 * 编辑只改 cron / 启停 / 并发 / 备注（任务行由启动登记产生，不提供新增与删除）；
 * 手动执行异步触发立即返回。执行与调度在 {@link MonitorJobScheduler}。
 */
@Service
public class MonitorJobService {

    /** 执行记录接口的默认条数与上限（非分页的「最近 N 条」，上限对齐分页契约的轻量档）。 */
    private static final int DEFAULT_LOG_LIMIT = 20;
    private static final int MAX_LOG_LIMIT = 100;

    private final SysJobRepository jobRepository;
    private final SysJobLogRepository jobLogRepository;
    private final MonitorJobScheduler jobScheduler;
    private final ConcurrentHashMap<Long, Object> applyLocks = new ConcurrentHashMap<>();

    public MonitorJobService(SysJobRepository jobRepository,
                             SysJobLogRepository jobLogRepository,
                             MonitorJobScheduler jobScheduler) {
        this.jobRepository = jobRepository;
        this.jobLogRepository = jobLogRepository;
        this.jobScheduler = jobScheduler;
    }

    /** 任务列表（按 id 升序）：available + 最近一次执行摘要。 */
    public List<MonitorJobVo> list() {
        List<SysJob> rows = jobRepository.listAllOrderedById();
        Map<Long, SysJobLog> lastLogs = latestLogByJobId(rows);
        return rows.stream()
                .map(row -> toVo(row, lastLogs.get(row.getId())))
                .toList();
    }

    /** 编辑 cron / 启停 / 并发 / 备注（null 不覆盖），行锁串行化后提交并按最新行重排。 */
    @Transactional
    public void update(Long id, MonitorJobUpdateCommand command) {
        SysJob job = jobRepository.findByIdForUpdate(id).orElse(null);
        if (job == null) {
            throw new BusinessException(201, "任务不存在");
        }
        if (command.cron() != null) {
            validateCron(command.cron());
            job.setCron(command.cron());
        }
        if (command.enabled() != null) {
            job.setEnabled(command.enabled());
        }
        if (command.concurrency() != null) {
            job.setConcurrency(command.concurrency());
        }
        if (command.remark() != null) {
            job.setRemark(command.remark());
        }
        if (!jobRepository.updateById(job)) {
            throw new BusinessException(201, "任务不存在");
        }
        applyAfterCommit(job);
    }

    private void applyAfterCommit(SysJob updated) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            Long jobId = updated.getId();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    synchronized (applyLocks.computeIfAbsent(jobId, ignored -> new Object())) {
                        SysJob latest = jobRepository.getById(jobId);
                        if (latest != null) {
                            jobScheduler.apply(latest);
                        } else {
                            SysJob disabled = new SysJob();
                            disabled.setId(jobId);
                            disabled.setEnabled(SysJob.ENABLED_OFF);
                            jobScheduler.apply(disabled);
                        }
                    }
                }
            });
            return;
        }
        jobScheduler.apply(updated);
    }

    /** 手动执行：任务行必须存在且 bean 存活；异步触发，立即返回。 */
    public void run(Long id) {
        SysJob job = jobRepository.getById(id);
        if (job == null) {
            throw new BusinessException(201, "任务不存在");
        }
        if (!jobScheduler.beanExists(job.getBeanName())) {
            throw new BusinessException(201, "任务不可用：bean 已不存在");
        }
        jobScheduler.runNow(id);
    }

    /** 最近 {@code limit} 条执行记录（新在前）；limit 缺省 20。 */
    public List<SysJobLog> logs(Long id, Integer limit) {
        if (jobRepository.getById(id) == null) {
            throw new BusinessException(201, "任务不存在");
        }
        int size = limit == null ? DEFAULT_LOG_LIMIT : limit;
        if (size < 1 || size > MAX_LOG_LIMIT) {
            throw new BusinessException(201, "limit 不合法");
        }
        return jobLogRepository.listRecentByJobId(id, size);
    }

    private void validateCron(String cron) {
        try {
            org.springframework.scheduling.support.CronExpression.parse(cron);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(201, "cron 表达式不合法");
        }
    }

    private Map<Long, SysJobLog> latestLogByJobId(List<SysJob> rows) {
        Map<Long, SysJobLog> latest = new LinkedHashMap<>();
        if (rows.isEmpty()) {
            return latest;
        }
        List<Long> jobIds = rows.stream().map(SysJob::getId).toList();
        List<SysJobLog> logs = jobLogRepository.listByJobIdsNewestFirst(jobIds);
        for (SysJobLog log : logs) {
            latest.putIfAbsent(log.getJobId(), log);
        }
        return latest;
    }

    private MonitorJobVo toVo(SysJob row, SysJobLog last) {
        MonitorJobVo vo = new MonitorJobVo();
        vo.setId(row.getId());
        vo.setName(row.getName());
        vo.setBeanName(row.getBeanName());
        vo.setCron(row.getCron());
        vo.setEnabled(row.getEnabled());
        vo.setConcurrency(row.getConcurrency());
        vo.setRemark(row.getRemark());
        vo.setAvailable(jobScheduler.beanExists(row.getBeanName()));
        if (last != null) {
            vo.setLastTriggerType(last.getTriggerType());
            vo.setLastStatus(last.getStatus());
            vo.setLastStartedAt(last.getStartedAt());
            vo.setLastDurationMs(last.getDurationMs());
            vo.setLastMessage(last.getMessage());
        }
        return vo;
    }

    /** 编辑命令：controller 从请求体装配，null 字段不覆盖。 */
    public record MonitorJobUpdateCommand(String cron, Integer enabled, Integer concurrency, String remark) {
    }
}
