package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.OaBusinessTemplate;
import com.lautung.lingshu.oa.process.mapper.OaBusinessTemplateMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 业务类型 → 审批模板映射持久化入口（#456，ADR 0086）。
 */
@Repository
public class OaBusinessTemplateRepository
        extends CrudRepository<OaBusinessTemplateMapper, OaBusinessTemplate> {

    /** 是否存在指向该模板的业务映射。 */
    public boolean existsByProcessTemplateId(Long processTemplateId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<OaBusinessTemplate>()
                .eq(OaBusinessTemplate::getProcessTemplateId, processTemplateId));
        return count != null && count > 0;
    }

    /** 全部业务映射行（通用发起页排除业务模板用）。 */
    public List<OaBusinessTemplate> listAll() {
        return baseMapper.selectList(null);
    }
}
