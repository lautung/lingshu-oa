package com.lautung.lingshu.oa.process.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.process.ProcessCc;
import org.apache.ibatis.annotations.Param;

import java.util.Date;

/**
 * 抄送授权 Mapper（ADR 0086）：读判存与插入走 XML，存活过滤显式写进 SQL（ADR 0050）。
 */
public interface OaProcessCcMapper extends BaseMapper<ProcessCc> {

    /** 该审批下该用户的有效抄送授权数（存活行）。 */
    long countActiveGrant(@Param("processId") Long processId, @Param("userId") Long userId);

    /** 插入抄送授权行；唯一键冲突由 service 按重复事件吞掉。 */
    int insertGrant(@Param("processId") Long processId,
                    @Param("userId") Long userId,
                    @Param("sourceType") String sourceType,
                    @Param("sourceKey") String sourceKey,
                    @Param("taskId") String taskId,
                    @Param("createTime") Date createTime,
                    @Param("updateTime") Date updateTime);
}
