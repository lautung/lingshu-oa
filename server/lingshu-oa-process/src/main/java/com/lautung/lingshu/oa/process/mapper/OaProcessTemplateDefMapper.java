package com.lautung.lingshu.oa.process.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import org.apache.ibatis.annotations.Select;

public interface OaProcessTemplateDefMapper extends BaseMapper<ProcessTemplateDef> {

    @Select("SELECT * FROM oa_process_template_def WHERE id = #{id} AND is_deleted = 0 FOR UPDATE")
    ProcessTemplateDef selectByIdForUpdate(Long id);
}
