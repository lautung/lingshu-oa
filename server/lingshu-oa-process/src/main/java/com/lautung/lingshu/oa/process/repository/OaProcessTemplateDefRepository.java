package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.process.mapper.OaProcessTemplateDefMapper;
import org.springframework.stereotype.Repository;

/**
 * 审批模板（模板层）持久化入口（ADR 0093/0094）。
 */
@Repository
public class OaProcessTemplateDefRepository
        extends CrudRepository<OaProcessTemplateDefMapper, ProcessTemplateDef> {
}
