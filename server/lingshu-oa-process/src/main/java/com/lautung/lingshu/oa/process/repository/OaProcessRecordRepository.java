package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessRecord;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.process.mapper.OaProcessRecordMapper;
import com.lautung.lingshu.oa.vo.process.ApprovalReassignRecordVo;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * 审批账本动作记录持久化入口（#456，ADR 0086）：详情账本、催办最近一条、历史处理人与
 * 催办标记读收在这里，service 不再构造 Wrapper。
 */
@Repository
public class OaProcessRecordRepository
        extends CrudRepository<OaProcessRecordMapper, ProcessRecord> {

    /** 某审批的全部动作记录（按主键升序保证插入顺序，避免二级索引扫描打乱时序）。 */
    public List<ProcessRecord> listByProcessId(Long processId) {
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessRecord>()
                .eq(ProcessRecord::getProcessId, processId)
                .orderByAsc(ProcessRecord::getId));
    }

    /** 某审批最近一条指定动作类型的记录（create_time 倒序 NULL 最后 LIMIT 1，#639 review）。 */
    public Optional<ProcessRecord> findLatestByAction(Long processId, String actionType) {
        List<ProcessRecord> rows = baseMapper.selectList(new LambdaQueryWrapper<ProcessRecord>()
                .eq(ProcessRecord::getProcessId, processId)
                .eq(ProcessRecord::getActionType, actionType)
                .last("ORDER BY create_time DESC NULLS LAST, id DESC LIMIT 1"));
        return rows.stream().findFirst();
    }

    /** 某审批下某操作人指定动作类型的记录数（历史处理人/转办/加签发起证据）。 */
    public long countByProcessAndOperatorAndActions(
            Long processId, Long userId, Collection<String> actionTypes) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<ProcessRecord>()
                .eq(ProcessRecord::getProcessId, processId)
                .eq(ProcessRecord::getOperateUserId, userId)
                .in(ProcessRecord::getActionType, actionTypes));
        return count == null ? 0L : count;
    }

    /**
     * 改派留痕分页（#602，评审 5107757272）：SQL 侧按 action_type 过滤、数据范围过滤、
     * id 倒序分页（V178 索引），避免全表扫描、无界 IN 与内存分页。
     */
    public IPage<ApprovalReassignRecordVo> pageReassignRecords(
            Page<ApprovalReassignRecordVo> page, String actionType, DataScope scope) {
        return baseMapper.selectReassignRecordsPage(page, actionType, scope);
    }

    /** 这些审批中在 since 之后存在指定动作类型的记录（催办标记判定）。 */
    public List<ProcessRecord> listByProcessIdsAndActionAfter(
            Collection<Long> processIds, String actionType, Date since) {
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessRecord>()
                .in(ProcessRecord::getProcessId, processIds)
                .eq(ProcessRecord::getActionType, actionType)
                .gt(ProcessRecord::getCreateTime, since));
    }
}
