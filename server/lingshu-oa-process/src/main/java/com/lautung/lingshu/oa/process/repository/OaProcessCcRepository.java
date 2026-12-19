package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessCc;
import com.lautung.lingshu.oa.process.mapper.OaProcessCcMapper;
import org.springframework.stereotype.Repository;

import java.util.Date;

/**
 * 抄送授权持久化入口（#456，ADR 0086）：新写 SQL 在 XML 里显式存活过滤。
 */
@Repository
public class OaProcessCcRepository extends CrudRepository<OaProcessCcMapper, ProcessCc> {

    /** 该审批下该用户的有效抄送授权数。 */
    public long countActiveGrant(Long processId, Long userId) {
        return baseMapper.countActiveGrant(processId, userId);
    }

    /** 插入抄送授权行；唯一键冲突由 service 按重复事件吞掉。 */
    public int insertGrant(Long processId, Long userId, String sourceType, String sourceKey, String taskId) {
        Date now = new Date();
        return baseMapper.insertGrant(processId, userId, sourceType, sourceKey, taskId, now, now);
    }
}
