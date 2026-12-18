package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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

    /** 全部已发布模板行锁读，按 id 升序（现存注解 SQL 保持原样）。 */
    public List<ProcessTemplate> listPublishedForUpdate() {
        return baseMapper.selectPublishedForUpdate();
    }
}
