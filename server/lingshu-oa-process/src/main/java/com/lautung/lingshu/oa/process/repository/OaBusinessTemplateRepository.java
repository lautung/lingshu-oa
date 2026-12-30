package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.OaBusinessTemplate;
import com.lautung.lingshu.oa.process.mapper.OaBusinessTemplateMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 业务类型 → 审批模板映射持久化入口（#456，ADR 0086；#567 绑定对象为模板层 id）。
 */
@Repository
public class OaBusinessTemplateRepository
        extends CrudRepository<OaBusinessTemplateMapper, OaBusinessTemplate> {

    /** 是否存在指向该审批模板（模板层 id）的业务映射。 */
    public boolean existsByProcessTemplateId(Long processTemplateId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<OaBusinessTemplate>()
                .eq(OaBusinessTemplate::getProcessTemplateId, processTemplateId));
        return count != null && count > 0;
    }

    /** 全部业务映射行（通用发起页排除业务模板、绑定管理页用）。 */
    public List<OaBusinessTemplate> listAll() {
        return baseMapper.selectList(null);
    }

    /** 行锁读取某业务类型的绑定（换绑事务首条 DB 查询）。 */
    public OaBusinessTemplate findByBusinessTypeForUpdate(String businessType) {
        return baseMapper.selectActiveByBusinessTypeForUpdate(businessType);
    }

    /** 按业务类型取当前绑定。 */
    public OaBusinessTemplate findByBusinessType(String businessType) {
        if (businessType == null) return null;
        return baseMapper.selectOne(new LambdaQueryWrapper<OaBusinessTemplate>()
                .eq(OaBusinessTemplate::getBusinessType, businessType));
    }

    /**
     * 绑定或换绑：已有行原地更新（主键 business_type 保证每种业务只有一行），没有则插入。
     * 调用方负责先校验目标模板并在事务内调用。
     */
    public void bind(String businessType, Long templateId) {
        OaBusinessTemplate existing = findByBusinessType(businessType);
        if (existing != null) {
            OaBusinessTemplate change = new OaBusinessTemplate();
            change.setBusinessType(businessType);
            change.setProcessTemplateId(templateId);
            baseMapper.updateById(change);
            return;
        }
        OaBusinessTemplate binding = new OaBusinessTemplate();
        binding.setBusinessType(businessType);
        binding.setProcessTemplateId(templateId);
        baseMapper.insert(binding);
    }
}
