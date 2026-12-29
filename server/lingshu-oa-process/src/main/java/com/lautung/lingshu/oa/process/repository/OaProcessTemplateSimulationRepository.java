package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessTemplateSimulation;
import com.lautung.lingshu.oa.process.mapper.OaProcessTemplateSimulationMapper;
import org.springframework.stereotype.Repository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 审批模板模拟运行记录持久化入口（#581，ADR 0086/0095）：按模板版本取最新记录与最新成功记录。
 */
@Repository
public class OaProcessTemplateSimulationRepository
        extends CrudRepository<OaProcessTemplateSimulationMapper, ProcessTemplateSimulation> {

    /** 某模板版本最近一次模拟运行（不论成败）；不存在返回空。 */
    public Optional<ProcessTemplateSimulation> findLatestByTemplateVersionId(Long processTemplateId) {
        if (processTemplateId == null) {
            return Optional.empty();
        }
        return latest(list(new LambdaQueryWrapper<ProcessTemplateSimulation>()
                .eq(ProcessTemplateSimulation::getProcessTemplateId, processTemplateId)));
    }

    /**
     * 某模板版本最近一次成功的模拟运行；#582 与当前内容指纹比对后判定「至少一次有效成功模拟」。
     */
    public Optional<ProcessTemplateSimulation> findLatestSuccessful(Long processTemplateId) {
        if (processTemplateId == null) {
            return Optional.empty();
        }
        return latest(list(new LambdaQueryWrapper<ProcessTemplateSimulation>()
                .eq(ProcessTemplateSimulation::getProcessTemplateId, processTemplateId)
                .eq(ProcessTemplateSimulation::getSuccess, 1)));
    }

    /** 该版本是否存在内容指纹匹配的成功模拟（#582 按指纹核对有效成功模拟）。 */
    public boolean existsSuccessfulWithFingerprint(Long processTemplateId, String contentFingerprint) {
        if (processTemplateId == null || contentFingerprint == null || contentFingerprint.isBlank()) {
            return false;
        }
        return !list(new LambdaQueryWrapper<ProcessTemplateSimulation>()
                .eq(ProcessTemplateSimulation::getProcessTemplateId, processTemplateId)
                .eq(ProcessTemplateSimulation::getSuccess, 1)
                .eq(ProcessTemplateSimulation::getContentFingerprint, contentFingerprint))
                .isEmpty();
    }

    /** 某模板版本的全部模拟记录（按 id 升序，供发布检查计算覆盖与警告，#582）。 */
    public List<ProcessTemplateSimulation> listByTemplateVersionId(Long processTemplateId) {
        if (processTemplateId == null) {
            return List.of();
        }
        return list(new LambdaQueryWrapper<ProcessTemplateSimulation>()
                .eq(ProcessTemplateSimulation::getProcessTemplateId, processTemplateId)
                .orderByAsc(ProcessTemplateSimulation::getId));
    }

    /** 某模板版本在指定内容指纹下的全部成功模拟（按 id 升序，#582）。 */
    public List<ProcessTemplateSimulation> listSuccessfulWithFingerprint(
            Long processTemplateId, String contentFingerprint) {
        if (processTemplateId == null || contentFingerprint == null || contentFingerprint.isBlank()) {
            return List.of();
        }
        return list(new LambdaQueryWrapper<ProcessTemplateSimulation>()
                .eq(ProcessTemplateSimulation::getProcessTemplateId, processTemplateId)
                .eq(ProcessTemplateSimulation::getSuccess, 1)
                .eq(ProcessTemplateSimulation::getContentFingerprint, contentFingerprint)
                .orderByAsc(ProcessTemplateSimulation::getId));
    }

    private static Optional<ProcessTemplateSimulation> latest(List<ProcessTemplateSimulation> rows) {
        if (rows == null || rows.isEmpty()) {
            return Optional.empty();
        }
        return rows.stream()
                .max(Comparator.comparing(ProcessTemplateSimulation::getId,
                        Comparator.nullsFirst(Comparator.naturalOrder())));
    }
}
