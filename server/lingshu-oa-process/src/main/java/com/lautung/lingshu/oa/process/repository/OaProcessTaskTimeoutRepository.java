package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessTaskTimeout;
import com.lautung.lingshu.oa.process.mapper.OaProcessTaskTimeoutMapper;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * 审批任务超时计时持久化入口（#603，ADR 0086）：到期扫描、按任务批量回读与
 * 多实例抢占（条件更新）收在这里；状态迁移一律条件更新，数据库层保证同一任务同一
 * 24 小时窗口只生效一次。
 */
@Repository
public class OaProcessTaskTimeoutRepository
        extends CrudRepository<OaProcessTaskTimeoutMapper, ProcessTaskTimeout> {

    /** 按任务 id 批量读取（待处理行标记超时/自动催办用，排除已删行）。 */
    public List<ProcessTaskTimeout> listByTaskIds(Collection<String> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return List.of();
        }
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessTaskTimeout>()
                .in(ProcessTaskTimeout::getTaskId, taskIds));
    }

    public Optional<ProcessTaskTimeout> findByTaskId(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(baseMapper.selectOne(new LambdaQueryWrapper<ProcessTaskTimeout>()
                .eq(ProcessTaskTimeout::getTaskId, taskId)));
    }

    /** 到期待催办行（不含行锁，供调度扫描；逐条在事务内按锁序重新锁定并复核）。 */
    public List<ProcessTaskTimeout> listDue(Date now, Date threshold) {
        if (now == null || threshold == null) {
            return List.of();
        }
        return baseMapper.selectDue(now, threshold);
    }

    /**
     * 条件抢占自动催办窗口：只有未关闭且从未催办或上次催办不晚于 threshold 的行才更新
     * last_auto_urge_at，返回 false 表示已被其他实例抢占或窗口未到。
     */
    public boolean claimAutoUrge(Long id, Date threshold, Date now) {
        if (id == null || now == null || threshold == null) {
            return false;
        }
        LambdaUpdateWrapper<ProcessTaskTimeout> update = new LambdaUpdateWrapper<>();
        update.eq(ProcessTaskTimeout::getId, id)
                .isNull(ProcessTaskTimeout::getClosedAt)
                .and(wrapper -> wrapper
                        .isNull(ProcessTaskTimeout::getLastAutoUrgeAt)
                        .or()
                        .le(ProcessTaskTimeout::getLastAutoUrgeAt, threshold))
                .set(ProcessTaskTimeout::getLastAutoUrgeAt, now);
        return baseMapper.update(new ProcessTaskTimeout(), update) > 0;
    }

    /** 条件关闭计时行（任务完成或审批终态）；已关闭的行不再改动。 */
    public boolean closeIfOpen(Long id, Date now) {
        if (id == null || now == null) {
            return false;
        }
        LambdaUpdateWrapper<ProcessTaskTimeout> update = new LambdaUpdateWrapper<>();
        update.eq(ProcessTaskTimeout::getId, id)
                .isNull(ProcessTaskTimeout::getClosedAt)
                .set(ProcessTaskTimeout::getClosedAt, now);
        return baseMapper.update(new ProcessTaskTimeout(), update) > 0;
    }
}
