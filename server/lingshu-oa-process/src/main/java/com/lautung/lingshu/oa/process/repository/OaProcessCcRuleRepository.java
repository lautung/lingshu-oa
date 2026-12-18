package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessCcRule;
import com.lautung.lingshu.oa.process.mapper.OaProcessCcRuleMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 抄送规则持久化入口（#456，ADR 0086）：节点命中读在 XML 里对规则行与用户行都显式存活过滤。
 */
@Repository
public class OaProcessCcRuleRepository extends CrudRepository<OaProcessCcRuleMapper, ProcessCcRule> {

    /** 节点命中的启用抄送用户 id。 */
    public List<Long> listEnabledRecipientUserIds(
            String processDefinitionKey, String taskDefinitionKey) {
        return baseMapper.selectEnabledRecipientUserIds(processDefinitionKey, taskDefinitionKey);
    }
}
