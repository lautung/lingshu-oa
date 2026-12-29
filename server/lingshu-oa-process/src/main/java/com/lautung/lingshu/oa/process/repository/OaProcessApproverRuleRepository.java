package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessApproverRule;
import com.lautung.lingshu.oa.process.mapper.OaProcessApproverRuleMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 审批人规则持久化入口（#456，ADR 0086）：按模板读规则与硬删收在这里，
 * 现有注解硬删 SQL 保持原样。
 */
@Repository
public class OaProcessApproverRuleRepository
        extends CrudRepository<OaProcessApproverRuleMapper, ProcessApproverRule> {

    /** 模板当前规则行，按节点 id 升序。 */
    public List<ProcessApproverRule> listByTemplateId(Long templateId) {
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessApproverRule>()
                .eq(ProcessApproverRule::getProcessTemplateId, templateId)
                .orderByAsc(ProcessApproverRule::getTaskDefinitionKey));
    }

    /** 一批模板版本的规则行（版本清单批量展示用，避免逐版本查询）。 */
    public List<ProcessApproverRule> listByTemplateIds(java.util.Collection<Long> templateIds) {
        if (templateIds == null || templateIds.isEmpty()) return List.of();
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessApproverRule>()
                .in(ProcessApproverRule::getProcessTemplateId, templateIds)
                .orderByAsc(ProcessApproverRule::getTaskDefinitionKey));
    }

    /** 硬删模板的规则行（整体替换与删模板用）。 */
    public int deleteByTemplateId(Long templateId) {
        return baseMapper.deleteByTemplateId(templateId);
    }
}
