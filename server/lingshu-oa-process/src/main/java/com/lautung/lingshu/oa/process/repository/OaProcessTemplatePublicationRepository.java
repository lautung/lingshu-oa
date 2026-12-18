package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessTemplatePublication;
import com.lautung.lingshu.oa.process.mapper.OaProcessTemplatePublicationMapper;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 审批模板发布记录持久化入口（#456，ADR 0086）：按模板取唯一发布记录。
 */
@Repository
public class OaProcessTemplatePublicationRepository
        extends CrudRepository<OaProcessTemplatePublicationMapper, ProcessTemplatePublication> {

    /** 模板的发布记录；不存在返回空。 */
    public Optional<ProcessTemplatePublication> findByTemplateId(Long templateId) {
        return Optional.ofNullable(baseMapper.selectOne(new LambdaQueryWrapper<ProcessTemplatePublication>()
                .eq(ProcessTemplatePublication::getProcessTemplateId, templateId)));
    }
}
