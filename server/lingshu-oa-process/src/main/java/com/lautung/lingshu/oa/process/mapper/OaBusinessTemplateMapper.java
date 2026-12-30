package com.lautung.lingshu.oa.process.mapper;

import com.lautung.lingshu.oa.model.process.OaBusinessTemplate;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;

/**
 * 业务类型 → 审批模板映射（ADR 0067，#289；#567 起指向模板层 id）。读侧按业务类型主键取行；
 * 换绑走行锁读（同一业务类型同时只保留一个绑定）。
 */
public interface OaBusinessTemplateMapper extends BaseMapper<OaBusinessTemplate> {

    @Select("SELECT * FROM oa_business_template WHERE business_type = #{businessType} "
            + "AND is_deleted = 0 FOR UPDATE")
    OaBusinessTemplate selectActiveByBusinessTypeForUpdate(String businessType);
}
