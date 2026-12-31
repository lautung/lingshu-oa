package com.lautung.lingshu.oa.process.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.process.ProcessTemplateSimulationScenario;
import org.apache.ibatis.annotations.Mapper;

/**
 * 审批模拟场景 Mapper（#605）：持久化入口只经
 * {@link com.lautung.lingshu.oa.process.repository.OaProcessTemplateSimulationScenarioRepository}。
 */
@Mapper
public interface OaProcessTemplateSimulationScenarioMapper
        extends BaseMapper<ProcessTemplateSimulationScenario> {
}
