package com.lautung.lingshu.oa.demo.mapper;

import com.lautung.lingshu.oa.model.process.Process;
import org.apache.ibatis.annotations.Param;

/**
 * 演示场景种子使用的只读查询与演示定时任务化妆更新（#457，ADR 0086）：
 * 抄送统计、任务改名与审批实例查找原样搬入 XML。
 */
public interface DemoScenarioMapper {

    /** carol 抄送到的去重审批实例数；与迁移种子同口径（不滤 {@code sys_user.is_deleted}）。 */
    Long countDistinctCopiedProcessIdsForCarol();

    /** 演示定时任务改名与备注；只改 name/remark，不动 enabled/cron/并发。 */
    int updateJobNameAndRemark(@Param("beanName") String beanName,
                               @Param("name") String name,
                               @Param("remark") String remark);

    /** 按发起人、模板与表单里 {@code demoScenario} 标记查找最近一条未删除审批实例。 */
    Process findScenario(@Param("userId") Long userId,
                         @Param("templateId") Long templateId,
                         @Param("formValuesPattern") String formValuesPattern);
}
