package com.lautung.lingshu.oa.kb.search.service;

import com.lautung.lingshu.oa.kb.search.repository.KbIndexOutboxRepository;
import com.lautung.lingshu.oa.model.kb.KbIndexOutbox;
import com.lautung.lingshu.oa.vo.kb.KbReindexStatusVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 手动重建检索索引（#640 T11 / #651，ADR 0112 / 编排 D13）：入队整文档重建任务（只带
 * doc/version 标识），由 Worker 异步按文档原子重建全部版本分块；重建期间旧分块继续可搜。
 */
@Service
public class KbSearchReindexService {

    private final KbIndexOutboxRepository outboxRepository;

    public KbSearchReindexService(KbIndexOutboxRepository outboxRepository) {
        this.outboxRepository = outboxRepository;
    }

    /** 为全部存活已发布文档入队重建任务（在途重复任务不重复入队），返回当前 Outbox 计数。 */
    @Transactional
    public KbReindexStatusVo reindex() {
        outboxRepository.enqueueReindexTasks();
        return status();
    }

    /** 当前 Outbox 各状态计数，供脚本轮询进度。 */
    public KbReindexStatusVo status() {
        Map<String, Long> counts = outboxRepository.countByStatus();
        KbReindexStatusVo vo = new KbReindexStatusVo();
        vo.setPending(counts.getOrDefault(KbIndexOutbox.STATUS_PENDING, 0L));
        vo.setProcessing(counts.getOrDefault(KbIndexOutbox.STATUS_PROCESSING, 0L));
        vo.setDone(counts.getOrDefault(KbIndexOutbox.STATUS_DONE, 0L));
        vo.setFailed(counts.getOrDefault(KbIndexOutbox.STATUS_FAILED, 0L));
        vo.setTotal(vo.getPending() + vo.getProcessing() + vo.getDone() + vo.getFailed());
        return vo;
    }
}
