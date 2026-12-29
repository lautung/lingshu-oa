package com.lautung.lingshu.oa.process.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.process.ProcessTemplateSimulation;
import org.apache.ibatis.annotations.Mapper;

/**
 * 审批模板模拟运行记录 Mapper（#581）：持久化入口只经
 * {@link com.lautung.lingshu.oa.process.repository.OaProcessTemplateSimulationRepository}。
 */
@Mapper
public interface OaProcessTemplateSimulationMapper extends BaseMapper<ProcessTemplateSimulation> {
}
