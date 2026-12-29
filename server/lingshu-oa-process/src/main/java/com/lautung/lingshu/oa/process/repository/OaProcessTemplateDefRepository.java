package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.process.mapper.OaProcessTemplateDefMapper;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 审批模板（模板层）持久化入口（ADR 0093/0094）。
 *
 * <p>写路径按列级 patch 收口（review #587）：用途/业务类型、元数据、启停与当前生效版本
 * 各写各的列，避免用旧快照整实体回写覆盖并发写入的其他列。
 */
@Repository
public class OaProcessTemplateDefRepository
        extends CrudRepository<OaProcessTemplateDefMapper, ProcessTemplateDef> {

    /** 模板层行锁读：必须作为依赖行锁串行化事务内的第一条 DB 查询。 */
    public Optional<ProcessTemplateDef> findByIdForUpdate(Long id) {
        if (id == null) return Optional.empty();
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /** 只写模板元数据列（名称/图标/类型/描述），不触碰用途、启停与当前生效版本。 */
    public boolean updateMetadata(Long id, String name, String iconUrl, Long processTypeId,
                                  String description) {
        if (id == null) return false;
        LambdaUpdateWrapper<ProcessTemplateDef> update = new LambdaUpdateWrapper<>();
        update.eq(ProcessTemplateDef::getId, id)
                .set(ProcessTemplateDef::getName, name)
                .set(ProcessTemplateDef::getIconUrl, iconUrl)
                .set(ProcessTemplateDef::getProcessTypeId, processTypeId)
                .set(ProcessTemplateDef::getDescription, description);
        return baseMapper.update(new ProcessTemplateDef(), update) > 0;
    }

    /** 只写用途与业务类型列（显式 set 支持清空 business_type）。 */
    public boolean updatePurpose(Long id, String purpose, String businessType) {
        if (id == null) return false;
        LambdaUpdateWrapper<ProcessTemplateDef> update = new LambdaUpdateWrapper<>();
        update.eq(ProcessTemplateDef::getId, id)
                .set(ProcessTemplateDef::getPurpose, purpose)
                .set(ProcessTemplateDef::getBusinessType, businessType);
        return baseMapper.update(new ProcessTemplateDef(), update) > 0;
    }

    /** 只写启停列：不覆盖并发发布写入的 current_version_id 或用途列。 */
    public boolean updateEnabled(Long id, boolean enabled) {
        if (id == null) return false;
        LambdaUpdateWrapper<ProcessTemplateDef> update = new LambdaUpdateWrapper<>();
        update.eq(ProcessTemplateDef::getId, id)
                .set(ProcessTemplateDef::getEnabled, enabled ? 1 : 0);
        return baseMapper.update(new ProcessTemplateDef(), update) > 0;
    }

    /** 只写当前生效版本列：不覆盖并发启停/用途/元数据写入。 */
    public boolean updateCurrentVersion(Long id, Long currentVersionId) {
        if (id == null) return false;
        LambdaUpdateWrapper<ProcessTemplateDef> update = new LambdaUpdateWrapper<>();
        update.eq(ProcessTemplateDef::getId, id)
                .set(ProcessTemplateDef::getCurrentVersionId, currentVersionId);
        return baseMapper.update(new ProcessTemplateDef(), update) > 0;
    }
}
