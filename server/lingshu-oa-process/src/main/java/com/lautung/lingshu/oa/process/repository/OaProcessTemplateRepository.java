package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.mapper.OaProcessTemplateMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 审批模板持久化入口（#456，ADR 0086）：分页、已发布查询与行锁读收在这里；
 * 现有注解锁读 SQL 保持原样。
 */
@Repository
public class OaProcessTemplateRepository
        extends CrudRepository<OaProcessTemplateMapper, ProcessTemplate> {

    /** 模板管理页分页（无额外条件，由 MP 逻辑删除过滤）。 */
    public IPage<ProcessTemplate> pageAll(Page<ProcessTemplate> page) {
        return baseMapper.selectPage(page, null);
    }

    /** 按流程定义键 + 状态取模板（已发布唯一性判定）。 */
    public List<ProcessTemplate> listByDefinitionKeyAndStatus(
            String processDefinitionKey, Integer status) {
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessTemplate>()
                .eq(ProcessTemplate::getProcessDefinitionKey, processDefinitionKey)
                .eq(ProcessTemplate::getStatus, status));
    }

    /** 按状态取全部模板（通用发起页）。 */
    public List<ProcessTemplate> listByStatus(Integer status) {
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessTemplate>()
                .eq(ProcessTemplate::getStatus, status));
    }

    /** 审批模板主行排他锁读（现存注解 SQL 保持原样）。 */
    public Optional<ProcessTemplate> findByIdForUpdate(Long id) {
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /**
     * 按客户端读取的修订 CAS 更新版本行（#574，ADR 0095）：只更新 patch 中非空字段
     * （沿用 null 不覆盖语义），成功时把 revision 写为 expectedRevision + 1。
     * WHERE id = ? AND revision = ? 兜底并发覆盖；返回 false 表示修订已变化或行已不存在。
     */
    public boolean updateVersionWithRevision(ProcessTemplate patch, int expectedRevision) {
        if (patch == null || patch.getId() == null) return false;
        patch.setRevision(expectedRevision + 1);
        return baseMapper.update(patch, new LambdaUpdateWrapper<ProcessTemplate>()
                .eq(ProcessTemplate::getId, patch.getId())
                .eq(ProcessTemplate::getRevision, expectedRevision)) > 0;
    }

    /** 同一模板全部版本行排他锁读，按 id 升序（#569 修订创建串行化用）。 */
    public List<ProcessTemplate> lockByTemplateId(Long templateId) {
        if (templateId == null) return List.of();
        return baseMapper.selectByTemplateIdForUpdate(templateId);
    }

    /** 模板内已用过的最大版本号（含逻辑删除版本，避免撞 (template_id, version_no) 唯一索引）。 */
    public int maxVersionNo(Long templateId) {
        if (templateId == null) return 0;
        return baseMapper.selectMaxVersionNo(templateId);
    }

    /** 全部已发布模板行锁读，按 id 升序（现存注解 SQL 保持原样）。 */
    public List<ProcessTemplate> listPublishedForUpdate() {
        return baseMapper.selectPublishedForUpdate();
    }

    /** 同一模板的全部版本行（按版本号升序，管理端模板详情/版本清单用）。 */
    public List<ProcessTemplate> listByTemplateId(Long templateId) {
        if (templateId == null) return List.of();
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessTemplate>()
                .eq(ProcessTemplate::getTemplateId, templateId)
                .orderByAsc(ProcessTemplate::getVersionNo)
                .orderByAsc(ProcessTemplate::getId));
    }

    /** 一批模板的全部版本行（列表页批量装配，避免逐模板查询）。 */
    public List<ProcessTemplate> listByTemplateIds(java.util.Collection<Long> templateIds) {
        if (templateIds == null || templateIds.isEmpty()) return List.of();
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessTemplate>()
                .in(ProcessTemplate::getTemplateId, templateIds)
                .orderByAsc(ProcessTemplate::getVersionNo)
                .orderByAsc(ProcessTemplate::getId));
    }

    /** 某模板当前未发布版本（最多一个，由服务层与唯一索引共同保证）。 */
    public List<ProcessTemplate> listUnpublishedByTemplateId(Long templateId) {
        if (templateId == null) return List.of();
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessTemplate>()
                .eq(ProcessTemplate::getTemplateId, templateId)
                .eq(ProcessTemplate::getStatus, com.lautung.lingshu.oa.process.ApprovalTemplateSupport.未发布));
    }
}
