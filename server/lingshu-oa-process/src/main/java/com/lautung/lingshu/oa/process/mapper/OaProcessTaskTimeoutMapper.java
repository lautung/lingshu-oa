package com.lautung.lingshu.oa.process.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.process.ProcessTaskTimeout;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Date;
import java.util.List;

/**
 * 审批任务超时计时 Mapper（#603）：到期待扫描读走注解 SQL，其余单表读写走 BaseMapper。
 */
public interface OaProcessTaskTimeoutMapper extends BaseMapper<ProcessTaskTimeout> {

    /** 尚未关闭、已到期且距上次自动催办已满 24 小时（或从未催办）的计时行，按 id 顺序。 */
    @Select("SELECT * FROM oa_process_task_timeout "
            + "WHERE closed_at IS NULL AND due_at <= #{now} "
            + "AND (last_auto_urge_at IS NULL OR last_auto_urge_at <= #{threshold}) "
            + "AND is_deleted = 0 ORDER BY id")
    List<ProcessTaskTimeout> selectDue(@Param("now") Date now, @Param("threshold") Date threshold);
}
