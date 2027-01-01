package com.lautung.lingshu.oa.kb.search.repository;

import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.kb.search.mapper.KbIndexOutboxMapper;
import com.lautung.lingshu.oa.model.kb.KbIndexOutbox;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 索引同步 Outbox 持久化入口（#651，ADR 0112）：入队与文档/快照写同事务（调用方持事务），
 * Worker 认领与状态推进经本类语义方法。
 */
@Repository
public class KbIndexOutboxRepository extends CrudRepository<KbIndexOutboxMapper, KbIndexOutbox> {

    /** 发布生效（新版本写入）同事务入队：只带 doc/version/目标摘要，不带内容与用户集。 */
    public void enqueueVersionIndex(Long docId, int versionNo, String digest) {
        KbIndexOutbox row = new KbIndexOutbox();
        row.setDocId(docId);
        row.setVersionNo(versionNo);
        row.setChunkNo(0);
        row.setDigest(digest);
        row.setEventType(KbIndexOutbox.EVENT_INDEX);
        row.setStatus(KbIndexOutbox.STATUS_PENDING);
        row.setAttempts(0);
        row.setNextAttemptTime(LocalDateTime.now());
        save(row);
    }

    /** 删文档同事务入队：Worker 清理该文档全部分块（查询侧已按 is_deleted 即时过滤）。 */
    public void enqueueDelete(Long docId) {
        KbIndexOutbox row = new KbIndexOutbox();
        row.setDocId(docId);
        row.setVersionNo(0);
        row.setChunkNo(0);
        row.setDigest(null);
        row.setEventType(KbIndexOutbox.EVENT_DELETE);
        row.setStatus(KbIndexOutbox.STATUS_PENDING);
        row.setAttempts(0);
        row.setNextAttemptTime(LocalDateTime.now());
        save(row);
    }

    public List<KbIndexOutbox> claimDue(int limit) {
        return baseMapper.selectDueForUpdateSkipLocked(limit);
    }

    public void markProcessing(List<Long> ids) {
        if (ids != null && !ids.isEmpty()) {
            baseMapper.markProcessing(ids);
        }
    }

    public void requeueStale(LocalDateTime cutoff) {
        baseMapper.requeueStale(cutoff);
    }

    public int enqueueReindexTasks() {
        return baseMapper.insertReindexTasks();
    }

    public Map<String, Long> countByStatus() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Map<String, Object> row : baseMapper.countByStatus()) {
            Object status = row.get("status");
            Object count = row.get("cnt");
            if (status != null && count instanceof Number number) {
                counts.put(status.toString(), number.longValue());
            }
        }
        return counts;
    }

    public void markDone(Long id) {
        baseMapper.markDone(id);
    }

    public void markRetry(Long id, int attempts, LocalDateTime nextAttemptTime, String lastError) {
        baseMapper.markRetry(id, attempts, nextAttemptTime, lastError);
    }

    public void markFailed(Long id, int attempts, String lastError) {
        baseMapper.markFailed(id, attempts, lastError);
    }
}
