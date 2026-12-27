package com.lautung.lingshu.oa.monitor.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.monitor.SysJob;
import com.lautung.lingshu.oa.monitor.mapper.SysJobMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 定时任务行持久化入口（#449，ADR 0086）：列表/启用行筛选与登记用的手写 SQL 收在这里，
 * service 不再构造 Wrapper 也不直接注入 Mapper。
 */
@Repository
public class SysJobRepository extends CrudRepository<SysJobMapper, SysJob> {

    /** 任务列表按 id 升序（普通读自动过滤软删行）。 */
    public List<SysJob> listAllOrderedById() {
        return baseMapper.selectList(new LambdaQueryWrapper<SysJob>().orderByAsc(SysJob::getId));
    }

    /** 按主键行锁读（{@code FOR UPDATE}）；不存在或已删返回空。调用方保证为事务内首条 DB 查询。 */
    public Optional<SysJob> findByIdForUpdate(Long id) {
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /** 启用（enabled=1）的任务行：启动装载调度用。 */
    public List<SysJob> listEnabled() {
        return baseMapper.selectList(new LambdaQueryWrapper<SysJob>()
                .eq(SysJob::getEnabled, SysJob.ENABLED_ON));
    }

    /**
     * 按 bean 名查任意行（包含软删行）：走 Mapper 手写 SQL 绕过 {@code @TableLogic}，
     * 登记才能看见软删行并以补回代替插新行（避免撞唯一键）。
     */
    public Optional<SysJob> findAnyByBeanName(String beanName) {
        return Optional.ofNullable(baseMapper.selectAnyByBeanName(beanName));
    }

    /** 补回软删行：只翻存活标记，不覆盖 cron / 启停 / 备注（Mapper 手写 SQL 原样转调）。 */
    public int resurrect(Long id) {
        return baseMapper.resurrect(id);
    }
}
