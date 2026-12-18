package com.lautung.lingshu.oa.demo.mapper;

import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 演示审批模板发布所需的只读查询（#457，ADR 0086）：按流程定义 key 取未删除模板 id，
 * 保留 {@code ORDER BY id} 且不叠加 {@code LIMIT 1}——调用方要靠行数判断「不唯一」。
 */
public interface DemoApprovalMapper {

    /** 按流程定义 key 取未删除模板 id，按 id 升序；可能为零行或多行。 */
    List<Long> selectIdsByProcessDefinitionKey(@Param("processDefinitionKey") String processDefinitionKey);
}
