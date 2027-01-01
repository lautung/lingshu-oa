package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.kb.search.service.KbIndexOutboxWorker;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
import com.lautung.lingshu.oa.support.PostgresTestFixtures;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #640 T11 / #651 中文全文检索、跨空间权限与索引同步在真实 PostgreSQL 上的合同（ADR 0112）：
 *
 * <ul>
 *   <li>Java 分词 + PG tsvector('simple') GIN + pg_trgm 兜底：标题/正文命中、单字与子串兜底、
 *       按章节段落分块（512 Tokens / 64 重叠）、按文档聚合与分页；</li>
 *   <li>默认正常空间可读发布当前版本 + 单篇分享；草稿/归档手动纳入；历史独立；无权标题、
 *       片段与计数零泄露；</li>
 *   <li>更新、删除、撤回、调岗后即时隔离；草稿与恢复草稿不进索引；</li>
 *   <li>同事务 Outbox、幂等、旧任务作废、陈旧锁回收、手动重建与操作日志。</li>
 * </ul>
 */
@PostgresDbIntegrationTest
class PostgresKbSearchDbIntegration {

    private static final long DEPT_A = 6521L;
    private static final long DEPT_B = 6522L;
    private static final long ADMIN_USER = 65210L;
    private static final long EDITOR = 65211L;
    private static final long READER = 65212L;
    private static final long OUTSIDER = 65213L;
    private static final long DEPT_USER = 65214L;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_kb_search_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private KbIndexOutboxWorker worker;

    private long restrictedSpaceId;
    private long privateSpaceId;
    private long archivedSpaceId;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, is_deleted) "
                + "VALUES (?, 0, ?, ?, 1, 1, 0)", DEPT_A, ",0," + DEPT_A + ",", "PG检索研发部");
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, is_deleted) "
                + "VALUES (?, 0, ?, ?, 2, 1, 0)", DEPT_B, ",0," + DEPT_B + ",", "PG检索市场部");
        insertUser(ADMIN_USER, "pgsearch_admin", "检索管理", DEPT_A);
        insertUser(EDITOR, "pgsearch_editor", "检索编辑", DEPT_A);
        insertUser(READER, "pgsearch_reader", "检索读者", DEPT_A);
        insertUser(OUTSIDER, "pgsearch_out", "检索外人", null);
        insertUser(DEPT_USER, "pgsearch_dept", "部门成员", DEPT_A);

        restrictedSpaceId = insertSpace("PG检索受限空间", "RESTRICTED", ADMIN_USER, 1);
        insertSpaceMember(restrictedSpaceId, "USER", ADMIN_USER, "ADMIN");
        insertSpaceMember(restrictedSpaceId, "USER", EDITOR, "EDIT");
        insertSpaceMember(restrictedSpaceId, "USER", READER, "READ");
        insertSpaceMember(restrictedSpaceId, "DEPT", DEPT_A, "READ");

        privateSpaceId = insertSpace("PG检索私有空间", "PRIVATE", ADMIN_USER, 1);
        insertSpaceMember(privateSpaceId, "USER", ADMIN_USER, "ADMIN");

        archivedSpaceId = insertSpace("PG检索归档空间", "ALL_READ", ADMIN_USER, 1);
        insertSpaceMember(archivedSpaceId, "USER", ADMIN_USER, "ADMIN");
    }

    @AfterEach
    void cleanFixtures() {
        resetFixtures();
    }

    @Test
    void indexesChineseContentInSectionChunksAndSearchesTitleBodyWithFallback() throws Exception {
        String editor = token(EDITOR, "pgsearch_editor");
        String reader = token(READER, "pgsearch_reader");
        String longText = "<h2>第一章 年假制度</h2><p>"
                + "员工入职满一年后享有年假。".repeat(55)
                + "</p><p>编号 OA-2024-01 的申请流程按制度执行。</p>"
                + "<h2>第二章 调休与加班</h2><p>调休申请需提前一天提交，审批通过后生效。</p>";
        long longDoc = createDoc(editor, restrictedSpaceId, "休假与调休制度", longText, 1);
        long titleDoc = createDoc(editor, restrictedSpaceId, "员工手册_特别条款", "<p>普通正文内容。</p>", 1);
        long draftDoc = createDoc(editor, restrictedSpaceId, "草稿标题_年假", "<p>草稿专属字样。</p>", 0);

        drainAll();

        // 分块：按章节段落切分、超窗分块、Token 上限与重叠、排除图片/附件解析
        List<Map<String, Object>> chunks = jdbcTemplate.queryForList(
                "SELECT chunk_no, content, token_count, title_text, body_text FROM kb_chunk "
                        + "WHERE doc_id = ? ORDER BY chunk_no", longDoc);
        assertTrue(chunks.size() >= 3, "长文按章节段落切成多块");
        for (int i = 0; i < chunks.size(); i++) {
            assertEquals(i + 1, ((Number) chunks.get(i).get("chunk_no")).intValue());
            int tokens = ((Number) chunks.get(i).get("token_count")).intValue();
            assertTrue(tokens > 0 && tokens <= 512, "每块 1..512 Tokens：实际 " + tokens);
            assertFalse(String.valueOf(chunks.get(i).get("content")).contains("<"), "分块为纯文本");
            assertTrue(String.valueOf(chunks.get(i).get("title_text")).contains("休假"), "标题分词入库");
        }
        String joined = String.join("\n", chunks.stream().map(row -> String.valueOf(row.get("content"))).toList());
        assertTrue(joined.contains("第一章 年假制度"));
        assertTrue(joined.contains("第二章 调休与加班"));
        String firstChunk = String.valueOf(chunks.get(0).get("content"));
        String secondChunk = String.valueOf(chunks.get(1).get("content"));
        assertTrue(firstChunk.contains(secondChunk.substring(0, 20)), "相邻块携带上一块尾部重叠");
        assertEquals(0, count("SELECT COUNT(*) FROM kb_chunk WHERE doc_id = " + draftDoc),
                "草稿不进索引");
        assertEquals(0, count("SELECT COUNT(*) FROM kb_index_outbox WHERE doc_id = " + draftDoc),
                "草稿不入队索引任务");

        // PG 生成列与 GIN 索引就位
        assertEquals("tsvector", jdbcTemplate.queryForObject(
                "SELECT udt_name FROM information_schema.columns "
                        + "WHERE table_name = 'kb_chunk' AND column_name = 'tsv'", String.class));
        assertEquals("ALWAYS", jdbcTemplate.queryForObject(
                "SELECT is_generated FROM information_schema.columns "
                        + "WHERE table_name = 'kb_chunk' AND column_name = 'tsv'", String.class));
        assertTrue(indexDefinitions("kb_chunk").stream().anyMatch(d -> d.contains("USING gin (tsv)")));
        assertTrue(indexDefinitions("kb_chunk").stream().anyMatch(d -> d.contains("gin_trgm_ops")));
        assertTrue(indexDefinitions("kb_doc_version").stream().anyMatch(d -> d.contains("gin_trgm_ops")));

        // 正文命中：按文档聚合（多块命中只回一行），片段含关键词
        MvcResult bodyHit = mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "年假").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        List<Map<String, Object>> records = records(bodyHit);
        List<Map<String, Object>> longHits = byDoc(records, longDoc);
        assertEquals(1, longHits.size(), "按文档聚合：同文档多块命中只返回一行");
        assertEquals(1, ((Number) longHits.get(0).get("versionNo")).intValue());
        assertEquals(1, ((Number) longHits.get(0).get("currentVersion")).intValue());
        assertEquals(1, ((Number) longHits.get(0).get("status")).intValue());
        assertEquals(Boolean.FALSE, longHits.get(0).get("history"));
        assertTrue(String.valueOf(longHits.get(0).get("snippet")).contains("年假"));
        assertTrue(((Number) longHits.get(0).get("chunkNo")).intValue() >= 1);
        assertTrue(byDoc(records, draftDoc).isEmpty(), "默认不返回草稿");

        // 标题命中（正文无关键词）与正文命中
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "特别条款").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records[?(@.docId==" + titleDoc + ")].title", hasItem("员工手册_特别条款")));
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "普通正文").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records[?(@.docId==" + titleDoc + ")]").isNotEmpty());

        // pg_trgm 兜底：单字（分词只产二元组，tsvector 命不中）与 ASCII 子串（词内片段）
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "假").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records[?(@.docId==" + longDoc + ")]").isNotEmpty());
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "024").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records[?(@.docId==" + longDoc + ")]").isNotEmpty());
        // 纯标点关键词不报错，按 ILIKE 兜底返回 0 行
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "，。").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));

        // 分页：多文档命中时 page/limit 生效、总数过滤后可数
        long p1 = createDoc(editor, restrictedSpaceId, "分页甲", "<p>分页关键字条款。</p>", 1);
        long p2 = createDoc(editor, restrictedSpaceId, "分页乙", "<p>分页关键字条款。</p>", 1);
        drainAll();
        MvcResult page1 = mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "分页关键字").param("page", "1").param("limit", "1")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andReturn();
        MvcResult page2 = mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "分页关键字").param("page", "2").param("limit", "1")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andReturn();
        long firstId = ((Number) records(page1).get(0).get("docId")).longValue();
        long secondId = ((Number) records(page2).get(0).get("docId")).longValue();
        assertTrue((firstId == p1 && secondId == p2) || (firstId == p2 && secondId == p1));
        assertEquals(0, count("SELECT COUNT(*) FROM kb_index_outbox WHERE status <> 'DONE'"));
    }

    @Test
    void defaultScopeDraftArchiveShareHistoryAndZeroLeak() throws Exception {
        String admin = token(ADMIN_USER, "pgsearch_admin");
        String editor = token(EDITOR, "pgsearch_editor");
        String reader = token(READER, "pgsearch_reader");
        String outsider = token(OUTSIDER, "pgsearch_out");

        long published = createDoc(editor, restrictedSpaceId, "发布文档_年假",
                "<p>发布正文：年假制度说明。</p>", 1);
        long draft = createDoc(editor, restrictedSpaceId, "草稿文档_年假",
                "<p>草稿专属字样：未发布。</p>", 0);
        long shared = createDoc(admin, privateSpaceId, "共享单篇", "<p>共享单篇专属字样。</p>", 1);
        createDoc(admin, privateSpaceId, "私有秘密", "<p>私有秘密专属字样。</p>", 1);
        createDoc(admin, archivedSpaceId, "归档文档", "<p>归档空间专属字样。</p>", 1);
        jdbcTemplate.update("UPDATE kb_space SET status = 0 WHERE id = ?", archivedSpaceId);
        mockMvc.perform(put("/admin/kb/work/docs/" + shared + "/members")
                        .header("token", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":" + OUTSIDER + ",\"role\":\"READ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        drainAll();

        // 默认：可读正常空间已发布当前版本；草稿/归档/他人私有文档零泄露（标题/片段/计数）
        MvcResult defaultHit = mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "年假").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        List<Map<String, Object>> defaultRecords = records(defaultHit);
        assertEquals(1, defaultRecords.size(), "仅已发布文档命中，草稿标题虽含年假也不泄露");
        assertEquals(published, ((Number) defaultRecords.get(0).get("docId")).longValue());
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "草稿专属字样").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.records.length()").value(0));
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "归档空间专属字样").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));

        // 单篇分享：空间外成员默认即可命中共享文档；未共享私有文档与计数零泄露
        MvcResult sharedHit = mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "共享单篇专属字样").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andReturn();
        assertEquals(shared, ((Number) records(sharedHit).get(0).get("docId")).longValue());
        MvcResult secretMiss = mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "私有秘密专属字样").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0))
                .andReturn();
        assertFalse(secretMiss.getResponse().getContentAsString().contains("私有秘密"));

        // includeDrafts：草稿隔离照旧（READ 成员看不到他人草稿）；创建人/空间 ADMIN 可见实时草稿
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "草稿专属字样").param("includeDrafts", "true")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        MvcResult draftHit = mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "草稿专属字样").param("includeDrafts", "true")
                        .header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andReturn();
        Map<String, Object> draftRow = records(draftHit).get(0);
        assertEquals(draft, ((Number) draftRow.get("docId")).longValue());
        assertEquals(0, ((Number) draftRow.get("versionNo")).intValue());
        assertEquals(0, ((Number) draftRow.get("status")).intValue());
        assertEquals(0, ((Number) draftRow.get("chunkNo")).intValue());
        assertEquals(Boolean.FALSE, draftRow.get("history"));
        assertTrue(String.valueOf(draftRow.get("snippet")).contains("草稿专属字样"));
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "草稿专属字样").param("includeDrafts", "true")
                        .header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "草稿专属字样").header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));

        // includeArchived：手动纳入归档空间可读内容
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "归档空间专属字样").param("includeArchived", "true")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));

        // 空间过滤：无权的空间只返回 0 行（不泄露存在性/计数）；按 spaceId 限定范围
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "年假").param("spaceId", String.valueOf(privateSpaceId))
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "年假").param("spaceId", String.valueOf(restrictedSpaceId))
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));

        // 历史独立：V2 移除旧词，默认搜不到；includeHistory=true 才命中 V1 且标 history
        long historyDoc = createDoc(editor, restrictedSpaceId, "条款版本",
                "<p>第一版：旧版专属字样，年假规定。</p>", 1);
        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", editor).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + historyDoc + ",\"title\":\"条款版本\",\"content\":"
                                + json("<p>第二版：新版专属字样，调休规定。</p>") + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.currentVersion").value(2));
        drainAll();
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "旧版专属字样").header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        MvcResult historyHit = mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "旧版专属字样").param("includeHistory", "true")
                        .header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andReturn();
        Map<String, Object> historyRow = records(historyHit).get(0);
        assertEquals(historyDoc, ((Number) historyRow.get("docId")).longValue());
        assertEquals(1, ((Number) historyRow.get("versionNo")).intValue());
        assertEquals(2, ((Number) historyRow.get("currentVersion")).intValue());
        assertEquals(Boolean.TRUE, historyRow.get("history"));
        assertTrue(String.valueOf(historyRow.get("snippet")).contains("旧版专属字样"));
        // includeHistory 下仍按文档聚合：多版本命中同一词只回一行
        MvcResult aggregated = mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "专属字样").param("includeHistory", "true")
                        .param("spaceId", String.valueOf(restrictedSpaceId)).header("token", editor))
                .andExpect(status().isOk())
                .andReturn();
        long historyDocs = records(aggregated).stream()
                .filter(row -> ((Number) row.get("docId")).longValue() == historyDoc).count();
        assertEquals(1, historyDocs);

        // 恢复草稿不进索引：建稿/草稿均不产生新分块或 Outbox；发布后才生成新版本并重建
        int revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM kb_doc WHERE id = ?", Integer.class, historyDoc);
        long outboxBeforeRestore = count("SELECT COUNT(*) FROM kb_index_outbox WHERE doc_id = " + historyDoc);
        long chunksBeforeRestore = count("SELECT COUNT(*) FROM kb_chunk WHERE doc_id = " + historyDoc);
        MvcResult restore = mockMvc.perform(post("/admin/kb/work/docs/" + historyDoc + "/versions/1/restore")
                        .param("baseRevision", String.valueOf(revision)).header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String restoreDraftId = JsonPath.read(
                restore.getResponse().getContentAsString(), "$.data.draftId");
        assertEquals(outboxBeforeRestore,
                count("SELECT COUNT(*) FROM kb_index_outbox WHERE doc_id = " + historyDoc),
                "恢复草稿不进索引 Outbox");
        assertEquals(chunksBeforeRestore,
                count("SELECT COUNT(*) FROM kb_chunk WHERE doc_id = " + historyDoc));
        mockMvc.perform(post("/admin/kb/work/docs/" + historyDoc + "/restore-draft/publish")
                        .param("draftId", restoreDraftId)
                        .param("baseRevision", String.valueOf(revision))
                        .header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        drainAll();
        MvcResult restored = mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "旧版专属字样").header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andReturn();
        assertEquals(3, ((Number) records(restored).get(0).get("versionNo")).intValue(),
                "恢复发布生成 V3 后旧词回到当前版本");

        // 撤回：读者默认搜不到，也不在 includeDrafts 泄露；创建人可手动纳入为草稿
        long withdrawn = createDoc(editor, restrictedSpaceId, "撤回文档", "<p>撤回专属字样。</p>", 1);
        drainAll();
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "撤回专属字样").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(post("/admin/kb/work/docs/" + withdrawn + "/withdraw").header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "撤回专属字样").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "撤回专属字样").param("includeDrafts", "true")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "撤回专属字样").param("includeDrafts", "true")
                        .header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].status").value(0));
    }

    @Test
    void updatesDeletesWithdrawsAndDeptTransferIsolateImmediately() throws Exception {
        String editor = token(EDITOR, "pgsearch_editor");
        String reader = token(READER, "pgsearch_reader");
        String deptUser = token(DEPT_USER, "pgsearch_dept");

        // 更新：新版本落库后旧版内容立即不再作为当前结果返回；Worker 处理前新内容暂不可搜，
        // 处理后新版本可搜，历史仍可 includeHistory 查到。
        long doc = createDoc(editor, restrictedSpaceId, "更新文档", "<p>旧内容关键字甲。</p>", 1);
        drainAll();
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "旧内容关键字甲")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", editor).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + doc + ",\"title\":\"更新文档\",\"content\":"
                                + json("<p>新内容关键字乙。</p>") + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.currentVersion").value(2));
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "旧内容关键字甲")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "新内容关键字乙")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        drainAll();
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "新内容关键字乙")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].versionNo").value(2));
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "旧内容关键字甲")
                        .param("includeHistory", "true").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].versionNo").value(1))
                .andExpect(jsonPath("$.data.records[0].history").value(true));

        // 删除：查询侧即时隔离，Worker 异步清分块并把 DELETE 任务标 DONE
        long deleted = createDoc(editor, restrictedSpaceId, "待删文档", "<p>删除专属字样。</p>", 1);
        drainAll();
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "删除专属字样")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(delete("/admin/kb/work/docs/" + deleted).header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "删除专属字样")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        assertEquals(1, count("SELECT COUNT(*) FROM kb_index_outbox WHERE doc_id = " + deleted
                + " AND event_type = 'DELETE' AND status = 'PENDING'"));
        drainAll();
        assertEquals(0, count("SELECT COUNT(*) FROM kb_chunk WHERE doc_id = " + deleted));
        assertEquals("DONE", jdbcTemplate.queryForObject(
                "SELECT status FROM kb_index_outbox WHERE doc_id = ? AND event_type = 'DELETE'",
                String.class, deleted));

        // 调岗即时隔离：DEPT 协作者实时读 sys_user.dept_id，不缓存可读用户集、无需重建索引
        long deptDoc = createDoc(editor, restrictedSpaceId, "部门文档", "<p>部门专属字样。</p>", 1);
        drainAll();
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "部门专属字样")
                        .header("token", deptUser))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/kb/work/spaces/" + restrictedSpaceId + "/search")
                        .param("keyword", "部门文档").header("token", deptUser))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].title", hasItem("部门文档")));
        jdbcTemplate.update("UPDATE sys_user SET dept_id = ? WHERE id = ?", DEPT_B, DEPT_USER);
        MvcResult transferred = mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "部门专属字样").header("token", deptUser))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.records.length()").value(0))
                .andReturn();
        assertFalse(transferred.getResponse().getContentAsString().contains("部门专属"));
        assertFalse(transferred.getResponse().getContentAsString().contains("部门文档"));
        mockMvc.perform(get("/admin/kb/work/spaces/" + restrictedSpaceId + "/search")
                        .param("keyword", "部门文档").header("token", deptUser))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        assertEquals(0, count("SELECT COUNT(*) FROM kb_index_outbox WHERE status <> 'DONE'"),
                "调岗隔离靠查询期实时权限，不需要重建索引");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = ? WHERE id = ?", DEPT_A, DEPT_USER);
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "部门专属字样")
                        .header("token", deptUser))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        assertTrue(count("SELECT COUNT(*) FROM kb_chunk WHERE doc_id = " + deptDoc) > 0);
    }

    @Test
    void outboxIdempotentStaleTaskDiscardedAndManualReindexBackfillsAllVersions() throws Exception {
        String editor = token(EDITOR, "pgsearch_editor");
        String reader = token(READER, "pgsearch_reader");
        String admin = adminToken();

        long doc = createDoc(editor, restrictedSpaceId, "重建文档", "<p>第一版重建关键字。</p>", 1);
        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", editor).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + doc + ",\"title\":\"重建文档\",\"content\":"
                                + json("<p>第二版重建关键字。</p>") + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 幂等：反复 drain 结果稳定，任务全部 DONE 后不再认领
        drainAll();
        long chunksAfterFirst = count("SELECT COUNT(*) FROM kb_chunk WHERE doc_id = " + doc);
        assertEquals(2, chunksAfterFirst, "V1 与 V2 各一块（旧任务被作废时由当前任务补建历史）");
        assertEquals(0, worker.drainOnce());
        assertEquals(chunksAfterFirst, count("SELECT COUNT(*) FROM kb_chunk WHERE doc_id = " + doc));
        assertEquals(0, count("SELECT COUNT(*) FROM kb_index_outbox WHERE status <> 'DONE'"));

        // 旧任务作废：人为插入过期版本任务与摘要不符任务，不覆盖新版分块
        jdbcTemplate.update("INSERT INTO kb_index_outbox (doc_id, version_no, chunk_no, digest, event_type, "
                        + "status, attempts, next_attempt_time, create_time, update_time) "
                        + "VALUES (?, 1, 0, 'stale-digest', 'INDEX', 'PENDING', 0, CURRENT_TIMESTAMP, "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", doc);
        jdbcTemplate.update("INSERT INTO kb_index_outbox (doc_id, version_no, chunk_no, digest, event_type, "
                        + "status, attempts, next_attempt_time, create_time, update_time) "
                        + "VALUES (?, 2, 0, 'wrong-digest', 'INDEX', 'PENDING', 0, CURRENT_TIMESTAMP, "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", doc);
        List<Map<String, Object>> before = jdbcTemplate.queryForList(
                "SELECT id, version_no, chunk_no, content FROM kb_chunk WHERE doc_id = ? ORDER BY id", doc);
        drainAll();
        List<Map<String, Object>> after = jdbcTemplate.queryForList(
                "SELECT id, version_no, chunk_no, content FROM kb_chunk WHERE doc_id = ? ORDER BY id", doc);
        assertEquals(before, after, "旧任务/错摘要任务不得覆盖新版已索引分块");
        assertEquals(0, count("SELECT COUNT(*) FROM kb_index_outbox WHERE status <> 'DONE'"));
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "第二版重建关键字")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].versionNo").value(2));

        // 崩溃遗留 PROCESSING 超过陈旧阈值：认领前回收重试并处理完成
        jdbcTemplate.update("INSERT INTO kb_index_outbox (doc_id, version_no, chunk_no, digest, event_type, "
                        + "status, attempts, next_attempt_time, locked_at, create_time, update_time) "
                        + "SELECT ?, version_no, 0, content_digest, 'INDEX', 'PROCESSING', 0, "
                        + "CURRENT_TIMESTAMP - interval '1 hour', CURRENT_TIMESTAMP - interval '1 hour', "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP FROM kb_doc_version "
                        + "WHERE doc_id = ? AND version_no = 2", doc, doc);
        drainAll();
        assertEquals(0, count("SELECT COUNT(*) FROM kb_index_outbox WHERE status <> 'DONE'"));

        // 手动 kb:reindex：无按钮点 205 记零日志；有权限 200 + 操作日志，Worker 补回被清掉的分块
        mockMvc.perform(post("/admin/kb/admin/reindex").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_oper_log WHERE title = '知识库·重建检索索引'"));
        jdbcTemplate.update("DELETE FROM kb_chunk WHERE doc_id = ?", doc);
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "第二版重建关键字")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(post("/admin/kb/admin/reindex").header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.pending").isNumber());
        assertEquals(1, count("SELECT COUNT(*) FROM sys_oper_log WHERE title = '知识库·重建检索索引' "
                + "AND oper_id = 1"));
        mockMvc.perform(post("/admin/kb/admin/reindex").header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM kb_index_outbox WHERE doc_id = " + doc
                + " AND version_no = 0 AND status = 'PENDING'"), "在途重建任务不重复入队");
        drainAll();
        assertEquals(2, count("SELECT COUNT(*) FROM kb_chunk WHERE doc_id = " + doc),
                "重建补回当前版与历史版分块");
        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "第一版重建关键字")
                        .param("includeHistory", "true").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/kb/admin/reindex/status").header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.pending").value(0))
                .andExpect(jsonPath("$.data.failed").value(0));
    }

    private void drainAll() {
        for (int i = 0; i < 20; i++) {
            if (worker.drainOnce() == 0) {
                return;
            }
        }
        throw new IllegalStateException("Outbox 未在预期轮次内清空");
    }

    private void insertUser(long id, String username, String name, Long deptId) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, dept_id, status, is_deleted) "
                + "VALUES (?, ?, 'pwd', ?, ?, 1, 0)", id, username, name, deptId);
    }

    private long insertSpace(String name, String visibility, long ownerId, int status) {
        jdbcTemplate.update("INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                + "VALUES (?, ?, ?, ?, 0, 0)", name, visibility, ownerId, status);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = ? AND is_deleted = 0", Long.class, name);
    }

    private void insertSpaceMember(long spaceId, String targetType, long targetId, String role) {
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, ?, ?, ?)", spaceId, targetType, targetId, role);
    }

    private String token(long userId, String username) {
        return authTokens.token(userId, username);
    }

    private String adminToken() {
        return PostgresTestFixtures.adminToken(authTokens);
    }

    private long createDoc(String token, long spaceId, String title, String content, int status)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":" + json(title)
                                + ",\"content\":" + json(content) + ",\"status\":" + status + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        Object raw = JsonPath.read(result.getResponse().getContentAsString(), "$.data.id");
        return raw instanceof Number number ? number.longValue() : Long.parseLong(String.valueOf(raw));
    }

    private List<Map<String, Object>> records(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.data.records");
    }

    private static List<Map<String, Object>> byDoc(List<Map<String, Object>> records, long docId) {
        return records.stream()
                .filter(row -> ((Number) row.get("docId")).longValue() == docId)
                .toList();
    }

    private List<String> indexDefinitions(String table) {
        return jdbcTemplate.queryForList(
                "SELECT indexdef FROM pg_indexes WHERE tablename = ?", String.class, table);
    }

    private long count(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }

    private void resetFixtures() {
        if (jdbcTemplate == null) {
            return;
        }
        jdbcTemplate.execute("DELETE FROM kb_index_outbox");
        jdbcTemplate.execute("DELETE FROM kb_chunk");
        jdbcTemplate.execute("DELETE FROM kb_doc_restore_draft");
        jdbcTemplate.execute("DELETE FROM oa_attachment");
        jdbcTemplate.execute("DELETE FROM kb_image");
        jdbcTemplate.execute("DELETE FROM kb_doc_member");
        jdbcTemplate.execute("DELETE FROM kb_doc_version");
        jdbcTemplate.execute("DELETE FROM kb_doc");
        jdbcTemplate.execute("DELETE FROM kb_space_member");
        jdbcTemplate.execute("DELETE FROM kb_space");
        jdbcTemplate.execute("DELETE FROM sys_oper_log");
        jdbcTemplate.execute("DELETE FROM sys_user WHERE id IN (65210, 65211, 65212, 65213, 65214)");
        jdbcTemplate.execute("DELETE FROM sys_dept WHERE id IN (6521, 6522)");
    }

    private static String json(String raw) {
        return "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
