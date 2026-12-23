package com.lautung.lingshu.oa.process.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.process.ProcessCcRule;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 抄送规则 Mapper（ADR 0086）：节点命中读 join {@code sys_user}，两条存活过滤都显式写进 SQL（ADR 0050）。
 */
public interface OaProcessCcRuleMapper extends BaseMapper<ProcessCcRule> {

    /** 流程定义键 + 任务定义键命中的启用用户 id（规则行与用户行都未删且用户启用）。 */
    List<Long> selectEnabledRecipientUserIds(@Param("processDefinitionKey") String processDefinitionKey,
                                             @Param("taskDefinitionKey") String taskDefinitionKey);
}
