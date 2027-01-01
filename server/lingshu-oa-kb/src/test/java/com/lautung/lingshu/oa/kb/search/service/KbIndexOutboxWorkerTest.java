package com.lautung.lingshu.oa.kb.search.service;

import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.search.config.KbSearchProperties;
import com.lautung.lingshu.oa.kb.search.repository.KbChunkRepository;
import com.lautung.lingshu.oa.kb.search.repository.KbIndexOutboxRepository;
import com.lautung.lingshu.oa.kb.search.support.KbSearchChunker;
import com.lautung.lingshu.oa.kb.version.repository.KbDocVersionRepository;
import com.lautung.lingshu.oa.model.kb.KbChunk;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import com.lautung.lingshu.oa.model.kb.KbDocVersion;
import com.lautung.lingshu.oa.model.kb.KbIndexOutbox;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Outbox Worker 的幂等、旧任务作废、整文档重建与失败退避（#651，ADR 0112 / 编排 D11）。
 * 失败路径无法在真实 PG 上自然触发（分块写库不依赖外部服务），用仓库替身覆盖重试与上限。
 */
class KbIndexOutboxWorkerTest {

    private static final long DOC_ID = 7001L;
    private static final long TASK_ID = 9001L;

    private final KbIndexOutboxRepository outbox = mock(KbIndexOutboxRepository.class);
    private final KbChunkRepository chunks = mock(KbChunkRepository.class);
    private final KbDocRepository docs = mock(KbDocRepository.class);
    private final KbDocVersionRepository versions = mock(KbDocVersionRepository.class);
    private final KbSearchProperties properties = new KbSearchProperties();
    private final KbIndexOutboxWorker worker = new KbIndexOutboxWorker(
            outbox, chunks, docs, versions, new KbSearchChunker(), properties,
            mock(PlatformTransactionManager.class));

    @BeforeEach
    void defaults() {
        properties.setOutboxBatchSize(20);
        properties.setOutboxMaxAttempts(5);
        properties.setOutboxRetryBase(Duration.ofSeconds(30));
        properties.setOutboxRetryMax(Duration.ofMinutes(10));
        when(outbox.claimDue(anyInt())).thenReturn(List.of());
    }

    @Test
    void currentVersionTaskRebuildsChunksAndBackfillsMissingHistory() {
        KbDoc doc = doc(2);
        KbDocVersion v2 = version(2, "d2", "<h2>年假</h2><p>员工入职满一年享有年假。</p>");
        KbDocVersion v1 = version(1, "d1", "<p>旧版制度正文。</p>");
        when(docs.getById(DOC_ID)).thenReturn(doc);
        when(versions.findByDocIdAndVersionNo(DOC_ID, 2)).thenReturn(v2);
        when(versions.listByDocIdOrderByVersionNoDesc(DOC_ID)).thenReturn(List.of(v2, v1));
        when(chunks.countByDocAndVersion(DOC_ID, 1)).thenReturn(0L);
        when(outbox.claimDue(20)).thenReturn(List.of(task(TASK_ID, 2, "d2", 0)));

        assertEquals(1, worker.drainOnce());

        verify(chunks).deleteByDocAndVersion(DOC_ID, 2);
        ArgumentCaptor<KbChunk> saved = ArgumentCaptor.forClass(KbChunk.class);
        verify(chunks, times(2)).save(saved.capture());
        List<KbChunk> rows = saved.getAllValues();
        assertEquals(2, rows.get(0).getVersionNo());
        assertTrue(rows.get(0).getTitleText().contains("制度"));
        assertTrue(rows.get(0).getBodyText().contains("员工"));
        assertEquals(1, rows.get(1).getVersionNo(), "被作废的历史版本由当前版本任务补建");
        verify(outbox).markDone(TASK_ID);
    }

    @Test
    void replayingTheSameTaskIsIdempotent() {
        KbDoc doc = doc(1);
        KbDocVersion v1 = version(1, "d1", "<p>制度正文。</p>");
        when(docs.getById(DOC_ID)).thenReturn(doc);
        when(versions.findByDocIdAndVersionNo(DOC_ID, 1)).thenReturn(v1);
        when(versions.listByDocIdOrderByVersionNoDesc(DOC_ID)).thenReturn(List.of(v1));
        when(outbox.claimDue(20)).thenReturn(List.of(task(TASK_ID, 1, "d1", 0)));

        worker.drainOnce();
        worker.drainOnce();

        verify(chunks, times(2)).deleteByDocAndVersion(DOC_ID, 1);
        verify(chunks, times(2)).save(any(KbChunk.class));
        verify(outbox, times(2)).markDone(TASK_ID);
    }

    @Test
    void staleTaskForOldVersionIsDiscardedWithoutTouchingNewerChunks() {
        KbDoc doc = doc(3);
        when(docs.getById(DOC_ID)).thenReturn(doc);
        when(outbox.claimDue(20)).thenReturn(List.of(task(TASK_ID, 2, "d2", 0)));

        assertEquals(1, worker.drainOnce());

        verifyNoInteractions(chunks);
        verify(versions, never()).findByDocIdAndVersionNo(anyLong(), anyInt());
        verify(outbox).markDone(TASK_ID);
    }

    @Test
    void taskWithMismatchedDigestIsDiscarded() {
        KbDoc doc = doc(1);
        KbDocVersion v1 = version(1, "new-digest", "<p>新正文。</p>");
        when(docs.getById(DOC_ID)).thenReturn(doc);
        when(versions.findByDocIdAndVersionNo(DOC_ID, 1)).thenReturn(v1);
        when(outbox.claimDue(20)).thenReturn(List.of(task(TASK_ID, 1, "stale-digest", 0)));

        worker.drainOnce();

        verifyNoInteractions(chunks);
        verify(outbox).markDone(TASK_ID);
    }

    @Test
    void failedTaskRetriesWithExponentialBackoffThenMarksFailedAtLimit() {
        KbDoc doc = doc(1);
        KbDocVersion v1 = version(1, "d1", "<p>制度正文。</p>");
        when(docs.getById(DOC_ID)).thenReturn(doc);
        when(versions.findByDocIdAndVersionNo(DOC_ID, 1)).thenReturn(v1);
        when(versions.listByDocIdOrderByVersionNoDesc(DOC_ID)).thenReturn(List.of(v1));
        when(chunks.save(any(KbChunk.class))).thenThrow(new IllegalStateException("boom"));
        when(outbox.claimDue(20)).thenReturn(List.of(task(TASK_ID, 1, "d1", 0)));

        worker.drainOnce();

        ArgumentCaptor<LocalDateTime> nextAttempt = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(outbox).markRetry(eq(TASK_ID), eq(1), nextAttempt.capture(), eq("boom"));
        long nowMillis = System.currentTimeMillis();
        long retryAtMillis = nextAttempt.getValue().atZone(ZoneId.systemDefault())
                .toInstant().toEpochMilli();
        assertTrue(retryAtMillis > nowMillis + 20_000, "第一次失败按 base 退避（30s）");
        assertTrue(retryAtMillis < nowMillis + 45_000, "退避约 30s，不应误用更长的间隔");
        verify(outbox, never()).markFailed(anyLong(), anyInt(), any());

        // 达到上限：直接 FAILED，不再排重试。
        when(outbox.claimDue(20)).thenReturn(List.of(task(TASK_ID, 1, "d1", 4)));
        worker.drainOnce();
        verify(outbox).markFailed(TASK_ID, 5, "boom");
    }

    @Test
    void lastErrorIsTruncatedToColumnWidth() {
        KbDoc doc = doc(1);
        when(docs.getById(DOC_ID)).thenReturn(doc);
        when(versions.findByDocIdAndVersionNo(DOC_ID, 1)).thenReturn(version(1, "d1", "<p>正文。</p>"));
        when(chunks.save(any(KbChunk.class))).thenThrow(new IllegalStateException("错".repeat(800)));
        when(outbox.claimDue(20)).thenReturn(List.of(task(TASK_ID, 1, "d1", 0)));

        worker.drainOnce();

        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        verify(outbox).markRetry(eq(TASK_ID), eq(1), any(LocalDateTime.class), error.capture());
        assertEquals(500, error.getValue().length());
    }

    @Test
    void deleteTaskAndDeletedDocBothPurgeChunks() {
        KbIndexOutbox delete = task(TASK_ID, 0, null, 0);
        delete.setEventType(KbIndexOutbox.EVENT_DELETE);
        when(outbox.claimDue(20)).thenReturn(List.of(delete));
        worker.drainOnce();
        verify(chunks).deleteByDoc(DOC_ID);
        verify(outbox).markDone(TASK_ID);

        when(docs.getById(DOC_ID)).thenReturn(null);
        when(outbox.claimDue(20)).thenReturn(List.of(task(TASK_ID + 1, 1, "d1", 0)));
        worker.drainOnce();
        verify(chunks, times(2)).deleteByDoc(DOC_ID);
        verify(outbox).markDone(TASK_ID + 1);
    }

    @Test
    void wholeDocReindexTaskRebuildsAllVersions() {
        KbDoc doc = doc(2);
        when(docs.getById(DOC_ID)).thenReturn(doc);
        when(versions.listByDocIdOrderByVersionNoDesc(DOC_ID)).thenReturn(List.of(
                version(2, "d2", "<p>新版正文。</p>"), version(1, "d1", "<p>旧版正文。</p>")));
        when(outbox.claimDue(20)).thenReturn(List.of(task(TASK_ID, 0, null, 0)));

        worker.drainOnce();

        verify(chunks).deleteByDoc(DOC_ID);
        verify(chunks, times(2)).save(any(KbChunk.class));
        verify(outbox).markDone(TASK_ID);
    }

    @Test
    void backoffDoublesAndCapsAtConfiguredMaximum() {
        assertEquals(Duration.ofSeconds(30), worker.backoff(1));
        assertEquals(Duration.ofSeconds(60), worker.backoff(2));
        assertEquals(Duration.ofSeconds(120), worker.backoff(3));
        assertEquals(Duration.ofMinutes(10), worker.backoff(20));
        assertFalse(worker.backoff(1).isNegative());
    }

    private static KbDoc doc(int currentVersion) {
        KbDoc doc = new KbDoc();
        doc.setId(DOC_ID);
        doc.setSpaceId(11L);
        doc.setNodeType("DOC");
        doc.setStatus(1);
        doc.setCurrentVersion(currentVersion);
        return doc;
    }

    private static KbDocVersion version(int versionNo, String digest, String content) {
        KbDocVersion version = new KbDocVersion();
        version.setDocId(DOC_ID);
        version.setVersionNo(versionNo);
        version.setTitle("制度文档");
        version.setContent(content);
        version.setContentDigest(digest);
        return version;
    }

    private static KbIndexOutbox task(long id, int versionNo, String digest, int attempts) {
        KbIndexOutbox task = new KbIndexOutbox();
        task.setId(id);
        task.setDocId(DOC_ID);
        task.setVersionNo(versionNo);
        task.setChunkNo(0);
        task.setDigest(digest);
        task.setEventType(KbIndexOutbox.EVENT_INDEX);
        task.setStatus(KbIndexOutbox.STATUS_PROCESSING);
        task.setAttempts(attempts);
        return task;
    }
}
