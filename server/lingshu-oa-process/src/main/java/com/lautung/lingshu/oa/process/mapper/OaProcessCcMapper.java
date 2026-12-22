package com.lautung.lingshu.oa.process.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.process.ProcessCc;
import org.apache.ibatis.annotations.Param;

/**
 * 抄送授权 Mapper（ADR 0086）：读判存走 XML 且显式带存活过滤（ADR 0050）；
 * 插入走 MyBatis-Plus 实体写入，公共字段由 handler 填充（ADR 0031）。
 */
public interface OaProcessCcMapper extends BaseMapper<ProcessCc> {

    /** 该审批下该用户的有效抄送授权数（存活行）。 */
    long countActiveGrant(@Param("processId") Long processId, @Param("userId") Long userId);
}
