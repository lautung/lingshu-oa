package com.lautung.lingshu.oa.kb.search.service;

import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.search.config.KbSearchProperties;
import com.lautung.lingshu.oa.kb.search.repository.KbChunkRepository;
import com.lautung.lingshu.oa.kb.search.repository.KbIndexOutboxRepository;
import com.lautung.lingshu.oa.kb.search.support.KbChineseTokenizer;
import com.lautung.lingshu.oa.kb.search.support.KbSearchChunker;
import com.lautung.lingshu.oa.kb.version.repository.KbDocVersionRepository;
import com.lautung.lingshu.oa.model.kb.KbChunk;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import com.lautung.lingshu.oa.model.kb.KbDocVersion;
import com.lautung.lingshu.oa.model.kb.KbIndexOutbox;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 索引同步 Outbox Worker（#640 T11 / #651，ADR 0112 / 编排 D11）：
 *
 * <ul>
 *   <li>{@code @Scheduled} 只做短轮询认领：PG {@code FOR UPDATE SKIP LOCKED} + LIMIT，事务内认领、
 *       事务外执行，认领批次交给 kb 私有 {@link ThreadPoolTaskExecutor}（不注册为 bean，仿
 *       {@code MonitorJobScheduler} 私有池）；</li>
 *   <li>Worker 事务只锁 Outbox 行，永远不拿 {@code kb_space} 锁（与文档写路径锁序无关）；</li>
 *   <li>幂等：分块按 (doc_id, version_no) 整版重建；旧任务（目标版本 != 文档当前版本、或版本摘要
 *       不符）直接作废，不覆盖新版；</li>
 *   <li>失败按指数退避重试，超过上限进 FAILED 并留截断后的最后一次错误；进程崩溃遗留的
 *       PROCESSING 行超过陈旧阈值后回收重试。</li>
 * </ul>
 */
@Service
public class KbIndexOutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(KbIndexOutboxWorker.class);
    private static final int MAX_ERROR_LENGTH = 500;
    private static final int EXECUTOR_POOL_SIZE = 2;
    private static final int EXECUTOR_QUEUE_CAPACITY = 64;

    private final KbIndexOutboxRepository outboxRepository;
    private final KbChunkRepository chunkRepository;
    private final KbDocRepository docRepository;
    private final KbDocVersionRepository versionRepository;
    private final KbSearchChunker chunker;
    private final KbSearchProperties properties;
    private final TransactionTemplate transactions;
    private ThreadPoolTaskExecutor executor;

    public KbIndexOutboxWorker(KbIndexOutboxRepository outboxRepository,
                               KbChunkRepository chunkRepository,
                               KbDocRepository docRepository,
                               KbDocVersionRepository versionRepository,
                               KbSearchChunker chunker,
                               KbSearchProperties properties,
                               PlatformTransactionManager transactionManager) {
        this.outboxRepository = outboxRepository;
        this.chunkRepository = chunkRepository;
        this.docRepository = docRepository;
        this.versionRepository = versionRepository;
        this.chunker = chunker;
        this.properties = properties;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @PostConstruct
    void startExecutor() {
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(EXECUTOR_POOL_SIZE);
        executor.setMaxPoolSize(EXECUTOR_POOL_SIZE);
        executor.setQueueCapacity(EXECUTOR_QUEUE_CAPACITY);
        executor.setThreadNamePrefix("kb-index-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
    }

    @PreDestroy
    void stopExecutor() {
        if (executor != null) {
            executor.shutdown();
        }
    }

    /** 调度池单线程短轮询：只认领并交给私有执行器，不在调度线程里做分块与写库。 */
    @Scheduled(
            fixedDelayString = "${lingshu.oa.kb.search.outbox-poll-interval:PT5S}",
            initialDelayString = "${lingshu.oa.kb.search.outbox-poll-interval:PT5S}")
    public void scheduledPoll() {
        if (!properties.isOutboxSchedulerEnabled()) {
            return;
        }
        try {
            pollOnce();
        } catch (RuntimeException failure) {
            log.warn("kb index outbox poll failed: {}", failure.getMessage());
        }
    }

    /** 认领一批到期任务并异步执行，返回认领数量。 */
    public int pollOnce() {
        List<KbIndexOutbox> batch = claimBatch();
        for (KbIndexOutbox task : batch) {
            executor.execute(() -> processSafely(task));
        }
        return batch.size();
    }

    /**
     * 认领一批到期任务并在当前线程同步执行完成（测试与确定性回放用的公开接缝）；与
     * {@link #pollOnce()} 共用同一认领与处理逻辑，只是执行线程不同。
     */
    public int drainOnce() {
        List<KbIndexOutbox> batch = claimBatch();
        for (KbIndexOutbox task : batch) {
            processSafely(task);
        }
        return batch.size();
    }

    private List<KbIndexOutbox> claimBatch() {
        return transactions.execute(status -> {
            outboxRepository.requeueStale(LocalDateTime.now().minus(properties.getOutboxStaleLock()));
            List<KbIndexOutbox> due = outboxRepository.claimDue(properties.getOutboxBatchSize());
            if (due == null || due.isEmpty()) {
                return List.of();
            }
            outboxRepository.markProcessing(due.stream().map(KbIndexOutbox::getId).toList());
            return due;
        });
    }

    private void processSafely(KbIndexOutbox task) {
        try {
            transactions.executeWithoutResult(status -> apply(task));
        } catch (RuntimeException failure) {
            log.warn("kb index outbox task failed id={} docId={} version={} attempts={}",
                    task.getId(), task.getDocId(), task.getVersionNo(), task.getAttempts(),
                    failure);
            recordFailure(task, failure);
        }
    }

    private void apply(KbIndexOutbox task) {
        if (task.getDocId() == null) {
            outboxRepository.markDone(task.getId());
            return;
        }
        if (KbIndexOutbox.EVENT_DELETE.equals(task.getEventType())) {
            chunkRepository.deleteByDoc(task.getDocId());
            outboxRepository.markDone(task.getId());
            return;
        }
        KbDoc doc = docRepository.getById(task.getDocId());
        if (doc == null) {
            // 文档已删（查询侧早已按 is_deleted 过滤）：清掉残留分块，任务完成。
            chunkRepository.deleteByDoc(task.getDocId());
            outboxRepository.markDone(task.getId());
            return;
        }
        if (task.getVersionNo() == null || task.getVersionNo() == 0) {
            rebuildWholeDoc(doc);
            outboxRepository.markDone(task.getId());
            return;
        }
        int currentVersion = doc.getCurrentVersion() == null ? 0 : doc.getCurrentVersion();
        if (currentVersion != task.getVersionNo()) {
            // 旧任务直接作废：不覆盖新版已索引结果（D11）。
            outboxRepository.markDone(task.getId());
            return;
        }
        KbDocVersion version = versionRepository.findByDocIdAndVersionNo(doc.getId(), task.getVersionNo());
        if (version == null
                || (task.getDigest() != null && !task.getDigest().equals(version.getContentDigest()))) {
            outboxRepository.markDone(task.getId());
            return;
        }
        rebuildVersion(version);
        backfillMissingVersions(doc, version.getVersionNo());
        outboxRepository.markDone(task.getId());
    }

    /** 手动重建 / 整文档任务：在单事务内按文档原子替换全部不可变版本的分块。 */
    private void rebuildWholeDoc(KbDoc doc) {
        chunkRepository.deleteByDoc(doc.getId());
        for (KbDocVersion version : versionRepository.listByDocIdOrderByVersionNoDesc(doc.getId())) {
            insertVersionChunks(version);
        }
    }

    private void rebuildVersion(KbDocVersion version) {
        chunkRepository.deleteByDocAndVersion(version.getDocId(), version.getVersionNo());
        insertVersionChunks(version);
    }

    /**
     * 补齐历史：若旧版本任务在发布新版本前尚未处理而被作废，由当前版本任务补建缺块的历史版本，
     * 保证 includeHistory 可检索（快照不可变，补建只 INSERT，不覆盖任何新版当前分块）。
     */
    private void backfillMissingVersions(KbDoc doc, int currentVersion) {
        for (KbDocVersion version : versionRepository.listByDocIdOrderByVersionNoDesc(doc.getId())) {
            if (version.getVersionNo() == null || version.getVersionNo().equals(currentVersion)) {
                continue;
            }
            if (chunkRepository.countByDocAndVersion(doc.getId(), version.getVersionNo()) == 0) {
                insertVersionChunks(version);
            }
        }
    }

    private void insertVersionChunks(KbDocVersion version) {
        List<KbSearchChunker.Chunk> chunks = chunker.chunk(version.getContent(),
                properties.getChunkTokens(), properties.getChunkOverlapTokens());
        String titleText = KbChineseTokenizer.searchText(version.getTitle());
        for (KbSearchChunker.Chunk chunk : chunks) {
            KbChunk row = new KbChunk();
            row.setDocId(version.getDocId());
            row.setVersionNo(version.getVersionNo());
            row.setChunkNo(chunk.chunkNo());
            row.setTitleText(titleText);
            row.setBodyText(KbChineseTokenizer.searchText(chunk.content()));
            row.setContent(chunk.content());
            row.setTokenCount(chunk.tokenCount());
            chunkRepository.save(row);
        }
    }

    private void recordFailure(KbIndexOutbox task, RuntimeException failure) {
        int attempts = (task.getAttempts() == null ? 0 : task.getAttempts()) + 1;
        String message = truncate(failure.getMessage() == null
                ? failure.getClass().getSimpleName()
                : failure.getMessage());
        try {
            transactions.executeWithoutResult(status -> {
                if (attempts >= properties.getOutboxMaxAttempts()) {
                    outboxRepository.markFailed(task.getId(), attempts, message);
                } else {
                    outboxRepository.markRetry(task.getId(), attempts,
                            LocalDateTime.now().plus(backoff(attempts)), message);
                }
            });
        } catch (RuntimeException updateFailure) {
            log.warn("unable to record kb index outbox failure id={}: {}",
                    task.getId(), updateFailure.getMessage());
        }
    }

    Duration backoff(int attempts) {
        long maxMillis = Math.max(0L, properties.getOutboxRetryMax().toMillis());
        long millis = Math.max(0L, properties.getOutboxRetryBase().toMillis());
        for (int i = 1; i < attempts && millis < maxMillis; i++) {
            millis = Math.min(maxMillis, millis * 2);
        }
        return Duration.ofMillis(Math.min(millis, maxMillis));
    }

    private static String truncate(String message) {
        if (message == null) {
            return "";
        }
        return message.length() <= MAX_ERROR_LENGTH ? message : message.substring(0, MAX_ERROR_LENGTH);
    }
}
