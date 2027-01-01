package com.lautung.lingshu.oa.kb.search.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.kb.KbIndexOutbox;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 索引同步 Outbox Mapper（#651，ADR 0112）：认领用 PostgreSQL
 * {@code FOR UPDATE SKIP LOCKED}，状态推进只写标识与错误摘要。
 */
public interface KbIndexOutboxMapper extends BaseMapper<KbIndexOutbox> {

    /** 认领到期 PENDING 任务（PG 专用：行锁 + SKIP LOCKED，事务内调用）。 */
    List<KbIndexOutbox> selectDueForUpdateSkipLocked(@Param("limit") int limit);

    /** 批量置为 PROCESSING 并记认领时间。 */
    int markProcessing(@Param("ids") Collection<Long> ids);

    /** 回收超过陈旧阈值仍停在 PROCESSING 的任务（进程崩溃兜底）。 */
    int requeueStale(@Param("cutoff") LocalDateTime cutoff);

    /** 手动重建：为全部存活已发布文档各入队一条整文档重建任务（幂等去重）。 */
    int insertReindexTasks();

    /** 按状态分组计数。 */
    List<Map<String, Object>> countByStatus();

    int markDone(@Param("id") Long id);

    int markRetry(@Param("id") Long id, @Param("attempts") int attempts,
                  @Param("nextAttemptTime") LocalDateTime nextAttemptTime,
                  @Param("lastError") String lastError);

    int markFailed(@Param("id") Long id, @Param("attempts") int attempts,
                   @Param("lastError") String lastError);
}
