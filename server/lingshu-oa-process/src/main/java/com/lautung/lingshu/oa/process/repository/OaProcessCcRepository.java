package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessCc;
import com.lautung.lingshu.oa.process.mapper.OaProcessCcMapper;
import org.springframework.stereotype.Repository;

/**
 * 抄送授权持久化入口（#456，ADR 0086）：新写 SQL 在 XML 里显式存活过滤。
 */
@Repository
public class OaProcessCcRepository extends CrudRepository<OaProcessCcMapper, ProcessCc> {

    /** 该审批下该用户的有效抄送授权数。 */
    public long countActiveGrant(Long processId, Long userId) {
        return baseMapper.countActiveGrant(processId, userId);
    }

    /**
     * 插入抄送授权行：走实体 {@code save}，create_time/update_time 由公共字段 handler 统一填充
     * （ADR 0031，不再手写应用时钟绕过 handler）；唯一键冲突由 service 按重复事件吞掉。
     */
    public boolean insertGrant(Long processId, Long userId, String sourceType, String sourceKey, String taskId) {
        ProcessCc grant = new ProcessCc();
        grant.setProcessId(processId);
        grant.setUserId(userId);
        grant.setSourceType(sourceType);
        grant.setSourceKey(sourceKey);
        grant.setTaskId(taskId);
        return save(grant);
    }
}
