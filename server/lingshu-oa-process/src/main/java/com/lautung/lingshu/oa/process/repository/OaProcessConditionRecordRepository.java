package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessConditionRecord;
import com.lautung.lingshu.oa.process.mapper.OaProcessConditionRecordMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 审批条件判断记录持久化入口（#580，ADR 0086）：只追加、按审批顺序读；不提供更新或删除方法。
 */
@Repository
public class OaProcessConditionRecordRepository
        extends CrudRepository<OaProcessConditionRecordMapper, ProcessConditionRecord> {

    /** 某审批的全部判断记录，按发生顺序（id 升序，与判断时间同序）。 */
    public List<ProcessConditionRecord> listByProcessId(Long processId) {
        if (processId == null) {
            return List.of();
        }
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessConditionRecord>()
                .eq(ProcessConditionRecord::getProcessId, processId)
                .orderByAsc(ProcessConditionRecord::getId));
    }

    /** 同一审批同一条件节点只记一次（保证多分支条件表达式逐条求值时只落一行）。 */
    public boolean existsByProcessIdAndConditionNodeId(Long processId, String conditionNodeId) {
        if (processId == null || conditionNodeId == null) {
            return false;
        }
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<ProcessConditionRecord>()
                .eq(ProcessConditionRecord::getProcessId, processId)
                .eq(ProcessConditionRecord::getConditionNodeId, conditionNodeId));
        return count != null && count > 0;
    }
}
