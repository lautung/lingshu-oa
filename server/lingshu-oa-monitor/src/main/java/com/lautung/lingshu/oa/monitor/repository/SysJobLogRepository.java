package com.lautung.lingshu.oa.monitor.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.monitor.SysJobLog;
import com.lautung.lingshu.oa.monitor.mapper.SysJobLogMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 定时任务执行记录持久化入口（#449，ADR 0086）：按任务取最近 N 条、批量取最近日志与
 * 保留策略手写 DELETE 收在这里，service 不再构造 Wrapper。
 */
@Repository
public class SysJobLogRepository extends CrudRepository<SysJobLogMapper, SysJobLog> {

    /**
     * 某任务最近 {@code limit} 条执行记录（新在前）：走分页拦截器的绑定参数 LIMIT，
     * 不拼 SQL 片段；{@code limit} 由调用方校验在 1..100。
     */
    public List<SysJobLog> listRecentByJobId(Long jobId, int limit) {
        Page<SysJobLog> window = new Page<>(1, limit, false);
        return baseMapper.selectPage(window, new LambdaQueryWrapper<SysJobLog>()
                .eq(SysJobLog::getJobId, jobId)
                .orderByDesc(SysJobLog::getId)).getRecords();
    }

    /** 一批任务的全部日志，新在前（调用方按 jobId 取第一条即最近一条）。 */
    public List<SysJobLog> listByJobIdsNewestFirst(List<Long> jobIds) {
        return baseMapper.selectList(new LambdaQueryWrapper<SysJobLog>()
                .in(SysJobLog::getJobId, jobIds)
                .orderByDesc(SysJobLog::getId));
    }

    /** 每任务只留最近 {@code keep} 条（Mapper 手写 DELETE 原样转调）。 */
    public int trimPerJob(Long jobId, int keep) {
        return baseMapper.trimPerJob(jobId, keep);
    }

    /** 全局只留最近 {@code keep} 条（Mapper 手写 DELETE 原样转调）。 */
    public int trimGlobal(int keep) {
        return baseMapper.trimGlobal(keep);
    }
}
