package com.lautung.lingshu.oa.demo.repository;

import com.lautung.lingshu.oa.demo.mapper.DemoScenarioMapper;
import com.lautung.lingshu.oa.model.process.Process;
import org.springframework.stereotype.Repository;

/**
 * 演示场景种子的持久化入口（#457，ADR 0086）：普通 {@code @Repository} 包装只读/写自定义
 * SQL Mapper（不继承 {@code CrudRepository}），不再向 seeder 暴露 SQL 或 Wrapper。
 */
@Repository
public class DemoScenarioRepository {

    private final DemoScenarioMapper scenarioMapper;

    public DemoScenarioRepository(DemoScenarioMapper scenarioMapper) {
        this.scenarioMapper = scenarioMapper;
    }

    /** carol 抄送到的去重审批实例数。 */
    public Long countCopiedProcessIdsForCarol() {
        return scenarioMapper.countDistinctCopiedProcessIdsForCarol();
    }

    /** 演示定时任务改名与备注；只改 name/remark，不碰 enabled/cron/并发。 */
    public void renameJob(String beanName, String name, String remark) {
        scenarioMapper.updateJobNameAndRemark(beanName, name, remark);
    }

    /** 按发起人、模板与表单里的 {@code demoScenario} 标记查找未删除审批实例；查不到返回 null。 */
    public Process findScenario(Long userId, Long templateId, String scenario) {
        String pattern = "%\"demoScenario\":\"" + scenario + "\"%";
        return scenarioMapper.findScenario(userId, templateId, pattern);
    }
}
