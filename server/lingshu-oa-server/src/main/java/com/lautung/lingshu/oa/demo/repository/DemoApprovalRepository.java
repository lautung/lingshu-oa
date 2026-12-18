package com.lautung.lingshu.oa.demo.repository;

import com.lautung.lingshu.oa.demo.mapper.DemoApprovalMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 演示审批模板发布的只读持久化入口（#457，ADR 0086）：{@link DemoApprovalMapper}
 * 不继承 {@code BaseMapper}，用普通 {@code @Repository} 包装（不继承 {@code CrudRepository}）。
 */
@Repository
public class DemoApprovalRepository {

    private final DemoApprovalMapper approvalMapper;

    public DemoApprovalRepository(DemoApprovalMapper approvalMapper) {
        this.approvalMapper = approvalMapper;
    }

    /** 按流程定义 key 取未删除模板 id（不唯一或不存在由调用方按行数判定）。 */
    public List<Long> findProcessTemplateIdsByDefinitionKey(String processDefinitionKey) {
        return approvalMapper.selectIdsByProcessDefinitionKey(processDefinitionKey);
    }
}
