package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.service.KbWorkService;
import com.lautung.lingshu.oa.kb.version.service.KbDocVersionDigest;
import com.lautung.lingshu.oa.model.kb.KbBusinessTypes;
import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.process.attachment.AttachmentMapper;
import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
import com.lautung.lingshu.oa.support.PostgresTestDatabase;
import com.lautung.lingshu.oa.support.PostgresTestFixtures;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.kb.KbDocDetailVo;
import com.lautung.lingshu.oa.vo.kb.KbDocSaveRequest;
import com.lautung.lingshu.oa.vo.kb.KbDocUpdateRequest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 知识文档版本在真实 PostgreSQL 上的合同（#640 T08 / #648，ADR 0110）：H2 盲区专用。
 *
 * <ul>
 *   <li>V4 存量回填：先在只到 V3 的空库插入「已发布 + 2 张图 + 2 个 ATTACHED 附件」的文档，再应用 V4，
 *       断言 V1 行摘要与运行时 {@code KbDocVersionDigest.of} 逐字相等（PG {@code string_agg} 的紧凑数组
 *       与 Java 的 {@code [1,2]} 同形），草稿 / 软删文档不回填，重复 migrate 不增行。</li>
 *   <li>双人并发：两名编辑者拿着同一 {@code baseRevision} 同时保存，在真实 {@code FOR UPDATE} 锁等待下
 *       仅一方成功，另一方 201 命名拒绝且不写任何列；SQL 层 CAS 对过期基线命中 0 行。</li>
 *   <li>附件引用计数：发布复制版本自有行（同 object_key）后，当前文档移除附件对象保留，删文档后两类行
 *       都 DELETED、引用归零才物理删。</li>
 * </ul>
 */
@PostgresDbIntegrationTest
@Import(PostgresKbVersionDbIntegration.ObjectStoreConfig.class)
class PostgresKbVersionDbIntegration {

    private static final long ADMIN_USER = 64910L;
    private static final long EDITOR_A = 64911L;
    private static final long EDITOR_B = 64912L;

    private static final String CONFLICT_MESSAGE = "文档已被他人修改，请对比后再保存";

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_kb_version_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private KbWorkService workService;

    @Autowired
    private com.lautung.lingshu.oa.kb.version.service.KbDocRestoreService restore;

    @Autowired
    private KbDocRepository docRepository;

    @Autowired
    private AttachmentMapper attachmentMapper;

    @Autowired
    private TestAttachmentObjectStore objectStore;

    private long spaceId;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        insertUser(ADMIN_USER, "pgkbv_admin", "版本管理");
        insertUser(EDITOR_A, "pgkbv_eda", "编辑甲");
        insertUser(EDITOR_B, "pgkbv_edb", "编辑乙");
        jdbcTemplate.update("INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                + "VALUES ('PGKBV版本空间', 'RESTRICTED', ?, 1, 0, 0)", ADMIN_USER);
        spaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = 'PGKBV版本空间' AND is_deleted = 0", Long.class);
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'ADMIN')", spaceId, ADMIN_USER);
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'EDIT')", spaceId, EDITOR_A);
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'EDIT')", spaceId, EDITOR_B);
    }

    @AfterEach
    void cleanFixtures() {
        resetFixtures();
    }

    /**
     * V4 存量回填（独立空库，不经 Spring 上下文）：只迁到 V3 → 裸 SQL 造存量数据 → 应用 V4。
     * 摘要平权用 ≥2 张图与 ≥2 个附件才有判别力：单元素数组没有逗号，看不出空格差异。
     */
    @Test
    void v4BackfillBuildsV1WhoseDigestEqualsTheRuntimeAlgorithmAndIsIdempotent() throws Exception {
        String database = PostgresTestDatabase.createEmptyDatabase("pg_kb_v4_backfill");
        flyway(database, "3").migrate();

        long backfillUser = 64990L;
        long spaceId;
        long publishedDocId;
        long draftDocId;
        long deletedDocId;
        List<Long> imageIds = new ArrayList<>();
        List<Long> attachmentIds = new ArrayList<>();
        try (Connection connection = PostgresTestDatabase.connect(database);
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                    + "VALUES (" + backfillUser + ", 'pgkbv_backfill', '', '回填用户', 1, 0)");
            spaceId = insertReturningId(statement, "INSERT INTO kb_space (name, visibility, owner_id, status, "
                    + "sort_no, is_deleted) VALUES ('PGKBV回填空间', 'ALL_READ', " + backfillUser + ", 1, 0, 0)");
            publishedDocId = insertDoc(statement, spaceId, backfillUser, "存量发布文档", "<p>存量正文</p>", 1, 0);
            draftDocId = insertDoc(statement, spaceId, backfillUser, "存量草稿", "<p>草稿正文</p>", 0, 0);
            deletedDocId = insertDoc(statement, spaceId, backfillUser, "存量已删文档", "<p>已删正文</p>", 1, 1);
            for (int i = 0; i < 2; i++) {
                imageIds.add(insertReturningId(statement, "INSERT INTO kb_image (doc_id, uploader_id, object_key, "
                        + "content_type, size) VALUES (" + publishedDocId + ", " + backfillUser
                        + ", 'kb/images/pg-backfill-" + i + "', 'image/png', 12)"));
            }
            for (int i = 0; i < 2; i++) {
                attachmentIds.add(insertReturningId(statement, "INSERT INTO oa_attachment (owner_user_id, storage_id, "
                        + "object_key, file_name, content_type, size_bytes, status, business_type, business_id) VALUES ("
                        + backfillUser + ", 'storage-pg-backfill-" + i + "', 'attachments/storage-pg-backfill-" + i
                        + "', 'backfill-" + i + ".pdf', 'application/pdf', 32, 'ATTACHED', 'kb.doc', "
                        + publishedDocId + ")"));
            }
            // 已软删的附件行与草稿上的附件都不进 V1 的 attachment_ids
            statement.execute("INSERT INTO oa_attachment (owner_user_id, storage_id, object_key, file_name, "
                    + "content_type, size_bytes, status, business_type, business_id) VALUES (" + backfillUser
                    + ", 'storage-pg-backfill-deleted', 'attachments/storage-pg-backfill-deleted', 'x.pdf', "
                    + "'application/pdf', 8, 'ATTACHED', 'kb.doc', " + publishedDocId + ")");
            statement.execute("UPDATE oa_attachment SET is_deleted = 1 WHERE storage_id = 'storage-pg-backfill-deleted'");
            statement.execute("INSERT INTO oa_attachment (owner_user_id, storage_id, object_key, file_name, "
                    + "content_type, size_bytes, status, business_type, business_id) VALUES (" + backfillUser
                    + ", 'storage-pg-draft', 'attachments/storage-pg-draft', 'draft.pdf', 'application/pdf', 8, "
                    + "'ATTACHED', 'kb.doc', " + draftDocId + ")");
        }

        assertEquals(1, flyway(database, "4").migrate().migrationsExecuted, "只应用 V4");

        try (Connection connection = PostgresTestDatabase.connect(database);
             Statement statement = connection.createStatement()) {
            assertEquals(1, count(statement, "SELECT COUNT(*) FROM kb_doc_version"), "只有已发布文档回填 V1");
            assertEquals(1, count(statement, "SELECT COUNT(*) FROM kb_doc_version WHERE doc_id = " + publishedDocId
                    + " AND version_no = 1 AND title = '存量发布文档' AND content = '<p>存量正文</p>'"
                    + " AND editor_id = " + backfillUser + " AND change_note = '历史发布基线'"
                    + " AND content_digest IS NOT NULL"), "V1 行字段齐全");
            assertEquals(KbDocVersionDigest.of("存量发布文档", "<p>存量正文</p>", imageIds, attachmentIds),
                    queryString(statement, "SELECT content_digest FROM kb_doc_version WHERE doc_id = "
                            + publishedDocId + " AND version_no = 1"),
                    "回填摘要必须与运行时算法同形（含多元素紧凑数组）");
            assertEquals("[" + imageIds.get(0) + "," + imageIds.get(1) + "]", queryString(statement,
                    "SELECT image_ids FROM kb_doc_version WHERE doc_id = " + publishedDocId));
            assertEquals("[" + attachmentIds.get(0) + "," + attachmentIds.get(1) + "]", queryString(statement,
                    "SELECT attachment_ids FROM kb_doc_version WHERE doc_id = " + publishedDocId));
            assertEquals(1, count(statement, "SELECT COUNT(*) FROM kb_doc WHERE id = " + publishedDocId
                    + " AND current_version = 1 AND revision = 0"), "已发布文档 current_version=1");
            assertEquals(1, count(statement, "SELECT COUNT(*) FROM kb_doc WHERE id = " + draftDocId
                    + " AND current_version = 0"), "草稿不回填");
            assertEquals(1, count(statement, "SELECT COUNT(*) FROM kb_doc WHERE id = " + deletedDocId
                    + " AND current_version = 0"), "软删文档不回填");

            // 版本自有附件行：同 object_key、新 storage_id、ATTACHED，只复制 ATTACHED 且未软删的源行
            long versionId = Long.parseLong(queryString(statement,
                    "SELECT id FROM kb_doc_version WHERE doc_id = " + publishedDocId));
            assertEquals(2, count(statement, "SELECT COUNT(*) FROM oa_attachment WHERE business_type = "
                    + "'kb.doc.version' AND business_id = " + versionId + " AND status = 'ATTACHED' AND is_deleted = 0"));
            assertEquals(2, count(statement, "SELECT COUNT(*) FROM oa_attachment v JOIN oa_attachment s "
                    + "ON s.object_key = v.object_key AND s.business_type = 'kb.doc' "
                    + "WHERE v.business_type = 'kb.doc.version' AND v.business_id = " + versionId
                    + " AND v.storage_id <> s.storage_id"), "版本行与源行共享 object_key 但 storage_id 不同");
        }

        // 幂等：重复 migrate 不再执行任何迁移，行数不变
        assertEquals(0, flyway(database, "4").migrate().migrationsExecuted);
        try (Connection connection = PostgresTestDatabase.connect(database);
             Statement statement = connection.createStatement()) {
            assertEquals(1, count(statement, "SELECT COUNT(*) FROM kb_doc_version"));
            assertEquals(6, count(statement, "SELECT COUNT(*) FROM oa_attachment"), "2 源 + 2 版本行 + 已删行 + 草稿行");
        }
    }

    @Test
    void uploadConfirmedDuringRestoreRemainsDownloadable() throws Exception {
        String editor = token(EDITOR_A, "pgkbv_eda");
        long docId = createPublished(EDITOR_A, "原版", "<p>旧</p>");
        uploadAndComplete(editor, docId, "replace.pdf", 32);
        var preview = restore.create(EDITOR_A, docId, 1, 1);
        long pending = prepareUpload(editor, docId, "concurrent.pdf", 32);
        try (var pool = Executors.newFixedThreadPool(2);
             var connection = jdbcTemplate.getDataSource().getConnection();
             var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("SELECT id FROM kb_doc WHERE id = " + docId + " FOR UPDATE");
            var publishing = pool.submit(() -> restore.publish(EDITOR_A, docId, preview.draftId(), 1));
            try {
                awaitBlockedOrFinished(publishing, "kb_doc");
                var confirming = pool.submit(() -> mockMvc.perform(post("/admin/attachments/" + pending + "/complete")
                        .header("token", editor)).andExpect(jsonPath("$.code").value(200)));
                awaitBlockedOrFinished(confirming, "kb_space");
                connection.commit();
                confirming.get(10, TimeUnit.SECONDS);
                publishing.get(10, TimeUnit.SECONDS);
            } finally {
                connection.rollback();
            }
        }
        mockMvc.perform(post("/admin/attachments/businesses/kb.doc/" + docId + "/" + pending + "/download-url")
                .header("token", editor)).andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void uploadConfirmedAfterConcurrentRemoveWithUndeletedTempObjectDoesNotResurrect() throws Exception {
        String editor = token(EDITOR_A, "pgkbv_eda");
        long docId = createPublished(EDITOR_A, "并发附件移除", "<p>旧</p>");
        long pending = prepareUpload(editor, docId, "race.pdf", 32);
        objectStore.failNextDelete();
        try (var pool = Executors.newFixedThreadPool(2);
             var connection = jdbcTemplate.getDataSource().getConnection();
             var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("SELECT id FROM kb_space WHERE id = " + spaceId + " FOR UPDATE");
            Future<MvcResult> removing = pool.submit(() -> mockMvc.perform(delete(
                            "/admin/attachments/businesses/kb.doc/" + docId + "/" + pending)
                            .header("token", editor)).andReturn());
            awaitLockWaiters(1);
            Future<MvcResult> confirming = pool.submit(() -> mockMvc.perform(post(
                            "/admin/attachments/" + pending + "/complete")
                            .header("token", editor)).andReturn());
            awaitLockWaiters(2);
            connection.commit();
            MvcResult removeResult = removing.get(10, TimeUnit.SECONDS);
            MvcResult confirmResult = confirming.get(10, TimeUnit.SECONDS);
            assertEquals(200, (int) JsonPath.read(removeResult.getResponse().getContentAsString(), "$.code"));
            assertEquals(205, (int) JsonPath.read(confirmResult.getResponse().getContentAsString(), "$.code"),
                    "锁后必须重读附件状态，不得复活已 DELETED 的附件");
            assertEquals(Attachment.DELETED, attachmentMapper.selectById(pending).getStatus());
            mockMvc.perform(post("/admin/attachments/businesses/kb.doc/" + docId + "/" + pending + "/download-url")
                            .header("token", editor))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(205))
                    .andExpect(jsonPath("$.message").value("没有操作权限"));
        }
    }

    private void awaitLockWaiters(int expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            int waiters = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND pid <> pg_backend_pid()
                        AND wait_event_type = 'Lock' AND query ILIKE '%kb_space%'
                    """, Integer.class);
            if (waiters >= expected) {
                return;
            }
            Thread.yield();
        }
        throw new AssertionError("等待 " + expected + " 个会话阻塞在 kb_space 锁上超时");
    }

    private void awaitBlockedOrFinished(Future<?> operation, String table) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!operation.isDone()) {
            if (Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                    SELECT EXISTS (SELECT FROM pg_stat_activity WHERE datname = current_database()
                        AND wait_event_type = 'Lock' AND query ILIKE ?)
                    """, Boolean.class, "%" + table + "%"))) {
                return;
            }
            assertTrue(System.nanoTime() < deadline, table);
        }
        operation.get();
    }

    @Test
    void publishAndNormalEditCompeteForOneRevision() throws Exception {
        long docId = createPublished(EDITOR_A, "原版", "<p>旧</p>");
        workService.updateDoc(EDITOR_B, updateRequest(docId, "现行", "<p>新</p>", 1));
        var preview = restore.create(EDITOR_A, docId, 1, 2);
        List<Throwable> results = ConcurrencyContractSupport.runConcurrent(List.of(
                () -> restore.publish(EDITOR_A, docId, preview.draftId(), 2),
                () -> workService.updateDoc(EDITOR_B, updateRequest(docId, "另存", "<p>另存</p>", 2))));
        assertEquals(1, results.stream().filter(java.util.Objects::isNull).count());
        assertTrue(results.stream().anyMatch(error -> error instanceof BusinessException business
                && business.getCode() == 201 && CONFLICT_MESSAGE.equals(business.getMessage())));
        assertEquals(3, revisionOf(docId));
        assertEquals(3, currentVersionOf(docId));
        assertEquals(results.get(0) == null ? "原版" : "另存", workService.getDocDetail(EDITOR_A, docId).getTitle());
        assertEquals(results.get(0) == null, restore.preview(EDITOR_A, docId) == null);
    }

    @Test
    void concurrentSavesWithTheSameBaseRevisionLetExactlyOnePartyWinOnPostgres() throws Exception {
        long docId = createPublished(EDITOR_A, "并发基线", "<p>并发正文</p>");
        int base = workService.getDocDetail(EDITOR_A, docId).getRevision();
        assertEquals(1, base);

        // 两名编辑者各自读到同一基线后同时保存：真实 FOR UPDATE 锁等待下只有一方能写成功
        String[] titles = {"甲的修改", "乙的修改"};
        String[] contents = {"<p>甲的正文</p>", "<p>乙的正文</p>"};
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                () -> workService.updateDoc(EDITOR_A, updateRequest(docId, titles[0], contents[0], base)),
                () -> workService.updateDoc(EDITOR_B, updateRequest(docId, titles[1], contents[1], base))));

        int succeeded = 0;
        int rejected = 0;
        String winnerTitle = null;
        String winnerContent = null;
        for (int i = 0; i < errors.size(); i++) {
            Throwable error = errors.get(i);
            if (error == null) {
                succeeded++;
                winnerTitle = titles[i];
                winnerContent = contents[i];
            } else if (error instanceof BusinessException business
                    && business.getCode() == 201 && CONFLICT_MESSAGE.equals(business.getMessage())) {
                rejected++;
            } else {
                throw new AssertionError("并发保存出现意外异常", error);
            }
        }
        assertEquals(1, succeeded, "恰好一方成功");
        assertEquals(1, rejected, "另一方命名拒绝");
        assertEquals(winnerTitle, jdbcTemplate.queryForObject(
                "SELECT title FROM kb_doc WHERE id = ?", String.class, docId), "落库的是赢家的修改");
        assertEquals(winnerContent, jdbcTemplate.queryForObject(
                "SELECT content FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals(base + 1, revisionOf(docId), "编辑基线只推进一次");
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kb_doc_version WHERE doc_id = ?", Integer.class, docId), "V1 + 赢家的一版");
        assertEquals(2, currentVersionOf(docId));

        // 输家再用过期基线保存：仍是 201，且不写任何列（标题 / 正文 / 基线 / 版本号都停在赢家的结果）
        BusinessException stale = assertThrows(BusinessException.class, () -> workService.updateDoc(
                EDITOR_A, updateRequest(docId, "过期基线", "<p>过期</p>", base)));
        assertEquals(201, stale.getCode());
        assertEquals(CONFLICT_MESSAGE, stale.getMessage());
        assertEquals(winnerTitle, jdbcTemplate.queryForObject(
                "SELECT title FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals(base + 1, revisionOf(docId));

        // SQL 层 CAS 兜底：绕过 service 的前置判定直接用过期基线更新，命中 0 行且不写任何列
        int changed = docRepository.updateDocEditable(docId, spaceId, "绕过前置", "<p>绕过</p>",
                1, LocalDateTime.of(2027, 1, 1, 12, 0), 0, EDITOR_A, base);
        assertEquals(0, changed, "过期 baseRevision 在 SQL 层命中 0 行");
        assertEquals(winnerTitle, jdbcTemplate.queryForObject(
                "SELECT title FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals(base + 1, revisionOf(docId));
    }

    @Test
    void attachmentRowsAreCopiedForVersionsAndObjectsGoAwayOnlyWhenUnreferencedOnPostgres() throws Exception {
        String edAToken = token(EDITOR_A, "pgkbv_eda");
        long docId = createDraft(edAToken, "带附件的文档", "<p>正文</p>");
        long attachmentId = uploadAndComplete(edAToken, docId, "pg-file.pdf", 32);
        String objectKey = attachmentMapper.selectById(attachmentId).getObjectKey();
        assertTrue(objectStore.contains(objectKey));

        // 发布 → V1：当前 kb.doc 附件行复制为版本自有行，同 object_key
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.currentVersion").value(1));
        long versionId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_doc_version WHERE doc_id = ? AND version_no = 1", Long.class, docId);
        long copiedId = jdbcTemplate.queryForObject(
                "SELECT id FROM oa_attachment WHERE business_type = ? AND business_id = ? AND is_deleted = 0",
                Long.class, KbBusinessTypes.KB_DOC_VERSION, versionId);
        Attachment copied = attachmentMapper.selectById(copiedId);
        assertEquals(objectKey, copied.getObjectKey());
        assertNotEquals(attachmentMapper.selectById(attachmentId).getStorageId(), copied.getStorageId());
        mockMvc.perform(get("/admin/kb/work/docs/" + docId + "/versions").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].versionNo").value(1))
                .andExpect(jsonPath("$.data[0].editorName").value("编辑甲"));

        // 当前文档移除附件：kb.doc 行 DELETED；引用计数仍认版本行，对象保留
        mockMvc.perform(delete("/admin/attachments/businesses/kb.doc/" + docId + "/" + attachmentId)
                        .header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(Attachment.DELETED, attachmentMapper.selectById(attachmentId).getStatus());
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_attachment WHERE object_key = ? AND status <> 'DELETED' AND is_deleted = 0",
                Long.class, objectKey), "同一 object_key 仍有一条未删引用（版本行）");
        assertTrue(objectStore.contains(objectKey), "被历史版本引用的对象不得物理删除");

        // 删除文档：kb.doc 与 kb.doc.version 两类行都 DELETED，引用归零后对象物理删；版本行保留
        mockMvc.perform(delete("/admin/kb/work/docs/" + docId).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(Attachment.DELETED, attachmentMapper.selectById(copied.getId()).getStatus());
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_attachment WHERE object_key = ? AND status <> 'DELETED' AND is_deleted = 0",
                Long.class, objectKey));
        assertFalse(objectStore.contains(objectKey));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kb_doc_version WHERE doc_id = ?", Integer.class, docId), "版本行保留");
        MvcResult gone = mockMvc.perform(get("/admin/kb/work/docs/" + docId + "/versions").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档不存在"))
                .andReturn();
        assertFalse(gone.getResponse().getContentAsString().contains("带附件的文档"), "删除后不泄露标题");
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    private static Flyway flyway(String database, String target) {
        return Flyway.configure()
                .dataSource(PostgresTestDatabase.jdbcUrl(database), PostgresTestDatabase.USER, PostgresTestDatabase.PASSWORD)
                .locations(PostgresDbIntegrationSupport.MIGRATION_LOCATION)
                .target(target)
                .load();
    }

    private static long insertDoc(Statement statement, long spaceId, long user, String title, String content,
                                  int status, int isDeleted) throws SQLException {
        return insertReturningId(statement, "INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, "
                + "content, status, sort_no, created_by, updated_by, publish_time, is_deleted) VALUES (" + spaceId
                + ", 0, ',0,', 'DOC', '" + title + "', '" + content + "', " + status + ", 0, " + user + ", " + user
                + ", CASE WHEN " + status + " = 1 THEN CURRENT_TIMESTAMP ELSE NULL END, " + isDeleted + ")");
    }

    private static long insertReturningId(Statement statement, String sql) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql + " RETURNING id")) {
            assertTrue(rows.next(), "INSERT ... RETURNING 未返回行: " + sql);
            return rows.getLong(1);
        }
    }

    private static int count(Statement statement, String sql) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            assertTrue(rows.next());
            return rows.getInt(1);
        }
    }

    private static String queryString(Statement statement, String sql) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            assertTrue(rows.next());
            return rows.getString(1);
        }
    }

    private long createPublished(long userId, String title, String content) {
        return createDoc(userId, title, content, 1);
    }

    private long createDraft(String token, String title, String content) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":\"" + title + "\",\"content\":\""
                                + content + "\",\"status\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.data.id")).longValue();
    }

    private long createDoc(long userId, String title, String content, int status) {
        KbDocSaveRequest request = new KbDocSaveRequest();
        request.setSpaceId(spaceId);
        request.setTitle(title);
        request.setContent(content);
        request.setStatus(status);
        KbDocDetailVo detail = workService.createDoc(userId, request);
        return detail.getId();
    }

    private static KbDocUpdateRequest updateRequest(long docId, String title, String content, int baseRevision) {
        KbDocUpdateRequest request = new KbDocUpdateRequest();
        request.setId(docId);
        request.setTitle(title);
        request.setContent(content);
        request.setBaseRevision(baseRevision);
        return request;
    }

    private int revisionOf(long docId) {
        return jdbcTemplate.queryForObject("SELECT revision FROM kb_doc WHERE id = ?", Integer.class, docId);
    }

    private int currentVersionOf(long docId) {
        return jdbcTemplate.queryForObject(
                "SELECT current_version FROM kb_doc WHERE id = ?", Integer.class, docId);
    }

    private long uploadAndComplete(String token, long businessId, String fileName, int sizeBytes) throws Exception {
        long attachmentId = prepareUpload(token, businessId, fileName, sizeBytes);
        mockMvc.perform(post("/admin/attachments/" + attachmentId + "/complete").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return attachmentId;
    }

    private long prepareUpload(String token, long businessId, String fileName, int sizeBytes) throws Exception {
        MvcResult grant = mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessType\":\"kb.doc\",\"businessId\":" + businessId
                                + ",\"fileName\":\"" + fileName + "\",\"contentType\":\"application/pdf\",\"sizeBytes\":"
                                + sizeBytes + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long attachmentId = ((Number) JsonPath.read(
                grant.getResponse().getContentAsString(), "$.data.attachmentId")).longValue();
        objectStore.put(attachmentMapper.selectById(attachmentId).getObjectKey(), sizeBytes, "application/pdf");
        return attachmentId;
    }

    private void insertUser(long id, String username, String name) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, ?, '', ?, 1, 0)", id, username, name);
    }

    private String token(long userId, String username) {
        return PostgresTestFixtures.token(authTokens, userId, username);
    }

    private void resetFixtures() {
        jdbcTemplate.update("DELETE FROM kb_doc_restore_draft");
        jdbcTemplate.update("DELETE FROM oa_attachment");
        jdbcTemplate.update("DELETE FROM kb_image");
        jdbcTemplate.update("DELETE FROM kb_doc_member");
        jdbcTemplate.update("DELETE FROM kb_doc_version");
        jdbcTemplate.update("DELETE FROM kb_doc");
        jdbcTemplate.update("DELETE FROM kb_space_member");
        jdbcTemplate.update("DELETE FROM kb_space");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id IN (?, ?, ?)", ADMIN_USER, EDITOR_A, EDITOR_B);
        objectStore.clear();
    }

    @TestConfiguration
    static class ObjectStoreConfig {

        @Bean
        @Primary
        TestAttachmentObjectStore testKbVersionAttachmentObjectStore() {
            return new TestAttachmentObjectStore();
        }
    }
}
