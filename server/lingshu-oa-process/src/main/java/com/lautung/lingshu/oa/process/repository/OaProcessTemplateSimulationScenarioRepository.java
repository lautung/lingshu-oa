package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessTemplateSimulationScenario;
import com.lautung.lingshu.oa.process.mapper.OaProcessTemplateSimulationScenarioMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 审批模拟场景持久化入口（#605，ADR 0086）：按模板/版本取场景与计数，软删走 CrudRepository。
 */
@Repository
public class OaProcessTemplateSimulationScenarioRepository
        extends CrudRepository<OaProcessTemplateSimulationScenarioMapper,
        ProcessTemplateSimulationScenario> {

    /**
     * 某模板版本的场景清单（按 id 升序）：归属模板层的场景跟随模板跨版本复用；
     * 历史/无模板层归属的场景回退按版本 id 匹配。
     */
    public List<ProcessTemplateSimulationScenario> listForVersion(Long versionId, Long templateId) {
        if (versionId == null && templateId == null) {
            return List.of();
        }
        LambdaQueryWrapper<ProcessTemplateSimulationScenario> query =
                new LambdaQueryWrapper<ProcessTemplateSimulationScenario>()
                        .orderByAsc(ProcessTemplateSimulationScenario::getId);
        if (templateId != null && versionId != null) {
            query.and(wrapper -> wrapper
                    .eq(ProcessTemplateSimulationScenario::getTemplateId, templateId)
                    .or(inner -> inner
                            .isNull(ProcessTemplateSimulationScenario::getTemplateId)
                            .eq(ProcessTemplateSimulationScenario::getProcessTemplateId, versionId)));
        } else if (templateId != null) {
            query.eq(ProcessTemplateSimulationScenario::getTemplateId, templateId);
        } else {
            query.eq(ProcessTemplateSimulationScenario::getProcessTemplateId, versionId);
        }
        return list(query);
    }

    /** 某模板版本的场景数量（上限判定用，同样兼容无模板层归属的旧行）。 */
    public long countForScope(Long versionId, Long templateId) {
        if (versionId == null && templateId == null) {
            return 0L;
        }
        LambdaQueryWrapper<ProcessTemplateSimulationScenario> query =
                new LambdaQueryWrapper<ProcessTemplateSimulationScenario>();
        if (templateId != null && versionId != null) {
            query.and(wrapper -> wrapper
                    .eq(ProcessTemplateSimulationScenario::getTemplateId, templateId)
                    .or(inner -> inner
                            .isNull(ProcessTemplateSimulationScenario::getTemplateId)
                            .eq(ProcessTemplateSimulationScenario::getProcessTemplateId, versionId)));
        } else if (templateId != null) {
            query.eq(ProcessTemplateSimulationScenario::getTemplateId, templateId);
        } else {
            query.eq(ProcessTemplateSimulationScenario::getProcessTemplateId, versionId);
        }
        return count(query);
    }
}
