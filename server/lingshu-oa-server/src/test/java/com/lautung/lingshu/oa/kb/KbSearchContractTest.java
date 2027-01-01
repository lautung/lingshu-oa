package com.lautung.lingshu.oa.kb;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #640 T11 / #651 检索索引同步、Outbox 入队、手动重建入口与标题检索可读谓词的 H2 合同。
 *
 * <p>H2 不跑 PostgreSQL 全文查询（{@code tsvector}/{@code pg_trgm} 为 PG 专属，D5）：检索命中、
 * 权限零泄露、更新/删除/撤回/调岗隔离与真实 Worker 行为由 {@code PostgresKbSearchDbIntegration}
 * 在真实 PostgreSQL 上验证；本类验跨库可测的同一事务 Outbox、重建端点权限与操作日志、
 * 入参校验，以及标题检索共用的 SQL 可读谓词。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_kb_search;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class KbSearchContractTest {

    private static final long DEPT_A = 6511L;
    private static final long DEPT_B = 6512L;
    private static final long ADMIN_USER = 65110L;
    private static final long EDITOR_A = 65111L;
    private static final long EDITOR_B = 65112L;
    private static final long READER = 65113L;
    private static final long OUTSIDER = 65114L;
    private static final long REINDEXER = 65115L;
    private static final long DEPT_USER = 65116L;
    private static final long ROLE_REINDEX = 65150L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    private long restrictedSpaceId;
    private long privateSpaceId;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, is_deleted) "
                + "VALUES (?, 0, ?, ?, 1, 1, 0)", DEPT_A, ",0," + DEPT_A + ",", "T651研发部");
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, is_deleted) "
                + "VALUES (?, 0, ?, ?, 2, 1, 0)", DEPT_B, ",0," + DEPT_B + ",", "T651市场部");
        insertUser(ADMIN_USER, "t651-admin", "检索管理", DEPT_A);
        insertUser(EDITOR_A, "t651-eda", "编辑甲", DEPT_A);
        insertUser(EDITOR_B, "t651-edb", "编辑乙", DEPT_B);
        insertUser(READER, "t651-reader", "只读员", DEPT_A);
        insertUser(OUTSIDER, "t651-out", "局外人", null);
        insertUser(REINDEXER, "t651-reindex", "索引管理员", DEPT_A);
        insertUser(DEPT_USER, "t651-dept", "部门成员", DEPT_A);

        restrictedSpaceId = insertSpace("T651受限空间", "RESTRICTED", ADMIN_USER, 1);
        insertSpaceMember(restrictedSpaceId, "USER", ADMIN_USER, "ADMIN");
        insertSpaceMember(restrictedSpaceId, "USER", EDITOR_A, "EDIT");
        insertSpaceMember(restrictedSpaceId, "USER", EDITOR_B, "EDIT");
        insertSpaceMember(restrictedSpaceId, "USER", READER, "READ");
        insertSpaceMember(restrictedSpaceId, "DEPT", DEPT_A, "READ");

        privateSpaceId = insertSpace("T651私有空间", "PRIVATE", ADMIN_USER, 1);
        insertSpaceMember(privateSpaceId, "USER", ADMIN_USER, "ADMIN");

        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, is_deleted) "
                + "VALUES (?, 'T651检索索引管理员', 't651_kb_reindex', 0)", ROLE_REINDEX);
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, ?, 0)",
                ROLE_REINDEX, REINDEXER);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) "
                + "SELECT ?, m.id, 0 FROM sys_menu m WHERE m.is_deleted = 0 "
                + "AND (m.path IN ('/business', '/business/kb', '/business/kb/spaces') "
                + "OR m.perms = 'kb:reindex')", ROLE_REINDEX);
    }

    @AfterEach
    void resetFixtures() {
        jdbcTemplate.execute("DELETE FROM kb_chunk");
        jdbcTemplate.execute("DELETE FROM kb_index_outbox");
        jdbcTemplate.execute("DELETE FROM kb_doc_restore_draft");
        jdbcTemplate.execute("DELETE FROM oa_attachment");
        jdbcTemplate.execute("DELETE FROM kb_image");
        jdbcTemplate.execute("DELETE FROM kb_doc_member");
        jdbcTemplate.execute("DELETE FROM kb_doc_version");
        jdbcTemplate.execute("DELETE FROM kb_doc");
        jdbcTemplate.execute("DELETE FROM kb_space_member");
        jdbcTemplate.execute("DELETE FROM kb_space");
        jdbcTemplate.execute("DELETE FROM sys_role_menu WHERE role_id = " + ROLE_REINDEX);
        jdbcTemplate.execute("DELETE FROM sys_user_role WHERE role_id = " + ROLE_REINDEX);
        jdbcTemplate.execute("DELETE FROM sys_role WHERE id = " + ROLE_REINDEX);
        jdbcTemplate.execute("DELETE FROM sys_user WHERE id IN (65110, 65111, 65112, 65113, 65114, 65115, 65116)");
        jdbcTemplate.execute("DELETE FROM sys_dept WHERE id IN (6511, 6512)");
        jdbcTemplate.execute("DELETE FROM sys_oper_log");
    }

    @Test
    void outboxEnqueuesInSameTransactionOnPublishUpdateDeleteAndNotOnDraftRestoreOrConflict() throws Exception {
        String editor = authTokens.token(EDITOR_A, "t651-eda");
        String admin = authTokens.token(ADMIN_USER, "t651-admin");

        long draftId = createDoc(editor, restrictedSpaceId, "T651草稿", "<p>草稿正文</p>", 0);
        assertEquals(0, count("SELECT COUNT(*) FROM kb_index_outbox"), "草稿不进索引，也不入队");
        assertEquals(0, count("SELECT COUNT(*) FROM kb_chunk"));

        // 草稿→发布：同一事务写 V1 快照并入队 INDEX(version_no=1, digest=摘要)
        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", editor).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + draftId + ",\"title\":\"T651草稿\",\"content\":"
                                + json("<p>草稿正文</p>") + ",\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.currentVersion").value(1));
        var firstTask = jdbcTemplate.queryForMap(
                "SELECT * FROM kb_index_outbox WHERE doc_id = ? ORDER BY id DESC LIMIT 1", draftId);
        assertEquals("INDEX", firstTask.get("EVENT_TYPE"));
        assertEquals(1, ((Number) firstTask.get("VERSION_NO")).intValue());
        assertEquals(0, ((Number) firstTask.get("CHUNK_NO")).intValue());
        assertEquals("PENDING", firstTask.get("STATUS"));
        assertEquals(0, ((Number) firstTask.get("ATTEMPTS")).intValue());
        assertEquals(64, String.valueOf(firstTask.get("DIGEST")).length());

        // 已发布原地编辑产生 V2；重复保存相同内容不增版也不入队
        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", editor).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + draftId + ",\"title\":\"T651草稿\",\"content\":"
                                + json("<p>第二版正文</p>") + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.currentVersion").value(2));
        assertEquals(2, count("SELECT COUNT(*) FROM kb_index_outbox"));
        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", editor).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + draftId + ",\"title\":\"T651草稿\",\"content\":"
                                + json("<p>第二版正文</p>") + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.currentVersion").value(2));
        assertEquals(2, count("SELECT COUNT(*) FROM kb_index_outbox"), "内容未变不增版也不入队");

        // 过期编辑基线被拒（201）：不写任何列，也不产生新 Outbox 行
        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", editor).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + draftId + ",\"title\":\"T651草稿\",\"content\":"
                                + json("<p>冲突正文</p>") + ",\"baseRevision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档已被他人修改，请对比后再保存"));
        assertEquals(2, count("SELECT COUNT(*) FROM kb_index_outbox"));

        // 恢复草稿建稿/取消不进索引
        int revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM kb_doc WHERE id = ?", Integer.class, draftId);
        mockMvc.perform(post("/admin/kb/work/docs/" + draftId + "/versions/1/restore")
                        .param("baseRevision", String.valueOf(revision)).header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(2, count("SELECT COUNT(*) FROM kb_index_outbox"));
        String restoreDraftId = JsonPath.read(
                mockMvc.perform(get("/admin/kb/work/docs/" + draftId + "/restore-draft")
                                .header("token", editor))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(), "$.data.draftId");
        mockMvc.perform(post("/admin/kb/work/docs/" + draftId + "/restore-draft/cancel")
                        .param("draftId", restoreDraftId).header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(2, count("SELECT COUNT(*) FROM kb_index_outbox"));

        // 撤回不增删历史分块任务（查询侧按 status 即时过滤）
        mockMvc.perform(post("/admin/kb/work/docs/" + draftId + "/withdraw").header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(2, count("SELECT COUNT(*) FROM kb_index_outbox"));

        // 删文档同事务入队 DELETE 任务
        mockMvc.perform(delete("/admin/kb/work/docs/" + draftId).header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        var deleteTask = jdbcTemplate.queryForMap(
                "SELECT * FROM kb_index_outbox WHERE doc_id = ? ORDER BY id DESC LIMIT 1", draftId);
        assertEquals("DELETE", deleteTask.get("EVENT_TYPE"));
        assertEquals(0, ((Number) deleteTask.get("VERSION_NO")).intValue());
        assertEquals(3, count("SELECT COUNT(*) FROM kb_index_outbox"));

        // 空间管理员也走同一路径：直接发布建 V1 入队
        long adminDoc = createDoc(admin, restrictedSpaceId, "T651管理发布", "<p>直接发布</p>", 1);
        assertEquals(1, count("SELECT COUNT(*) FROM kb_index_outbox WHERE doc_id = " + adminDoc));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT digest FROM kb_index_outbox WHERE doc_id = ?", String.class, adminDoc));
    }

    @Test
    void manualReindexRequiresPermissionWritesOperLogAndDeduplicatesInFlightTasks() throws Exception {
        String editor = authTokens.token(EDITOR_A, "t651-eda");
        String reader = authTokens.token(READER, "t651-reader");
        String reindexer = authTokens.token(REINDEXER, "t651-reindex");

        long published = createDoc(editor, restrictedSpaceId, "T651发布", "<p>发布正文</p>", 1);
        createDoc(editor, restrictedSpaceId, "T651草稿", "<p>草稿正文</p>", 0);
        long removed = createDoc(editor, restrictedSpaceId, "T651待删", "<p>待删正文</p>", 1);
        mockMvc.perform(delete("/admin/kb/work/docs/" + removed).header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long before = count("SELECT COUNT(*) FROM kb_index_outbox");

        mockMvc.perform(post("/admin/kb/admin/reindex").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(get("/admin/kb/admin/reindex/status").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        assertEquals(before, count("SELECT COUNT(*) FROM kb_index_outbox"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_oper_log WHERE title = '知识库·重建检索索引'"));

        mockMvc.perform(post("/admin/kb/admin/reindex").header("token", reindexer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.pending").isNumber())
                .andExpect(jsonPath("$.data.total").isNumber());
        assertEquals(1, count("SELECT COUNT(*) FROM kb_index_outbox WHERE doc_id = " + published
                + " AND version_no = 0 AND event_type = 'INDEX' AND status = 'PENDING'"));
        assertEquals(0, count("SELECT COUNT(*) FROM kb_index_outbox WHERE version_no = 0 AND event_type = 'INDEX' "
                + "AND doc_id <> " + published), "只重建存活已发布文档，不含草稿与已删文档");
        assertEquals(1, count("SELECT COUNT(*) FROM sys_oper_log WHERE title = '知识库·重建检索索引' "
                + "AND oper_id = " + REINDEXER));

        // 重复触发不重复入队在途任务；状态端点可读
        mockMvc.perform(post("/admin/kb/admin/reindex").header("token", reindexer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM kb_index_outbox WHERE doc_id = " + published
                + " AND version_no = 0 AND status = 'PENDING'"));
        mockMvc.perform(get("/admin/kb/admin/reindex/status").header("token", reindexer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.pending").isNumber());
        assertEquals(2, count("SELECT COUNT(*) FROM sys_oper_log WHERE title = '知识库·重建检索索引'"),
                "每次成功 POST 记一行操作日志");
    }

    @Test
    void blankKeywordPagingAndKeywordLengthValidateWithoutQuerying() throws Exception {
        String reader = authTokens.token(READER, "t651-reader");

        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "   ").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records.length()").value(0))
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.current").value(1))
                .andExpect(jsonPath("$.data.size").value(10));

        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "长".repeat(201)).header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("检索关键字过长"));

        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "年假").param("page", "0").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("页码必须大于等于 1"));

        mockMvc.perform(get("/admin/kb/work/search")
                        .param("keyword", "年假").param("limit", "501").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("每页记录数必须在 1 到 500 之间"));

        mockMvc.perform(get("/admin/kb/work/search").param("keyword", "年假"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    void titleSearchUsesSharedReadablePredicateForDraftIsolationAndSingleDocShare() throws Exception {
        String admin = authTokens.token(ADMIN_USER, "t651-admin");
        String editorA = authTokens.token(EDITOR_A, "t651-eda");
        String reader = authTokens.token(READER, "t651-reader");
        String outsider = authTokens.token(OUTSIDER, "t651-out");
        String deptUser = authTokens.token(DEPT_USER, "t651-dept");

        createDoc(admin, restrictedSpaceId, "T651_接口规范_发布", "<p>发布正文</p>", 1);
        long draftId = createDoc(editorA, restrictedSpaceId, "T651_接口规范_草稿", "<p>草稿正文</p>", 0);
        long sharedDoc = createDoc(admin, privateSpaceId, "T651_共享_接口规范", "<p>共享正文</p>", 1);
        createDoc(admin, privateSpaceId, "T651_秘密_接口规范", "<p>秘密正文</p>", 1);
        mockMvc.perform(put("/admin/kb/work/docs/" + sharedDoc + "/members")
                        .header("token", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":" + OUTSIDER + ",\"role\":\"READ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 空间 READ 及 DEPT 协作者：只见已发布，不见他人草稿
        for (String token : new String[]{reader, deptUser}) {
            mockMvc.perform(get("/admin/kb/work/spaces/" + restrictedSpaceId + "/search")
                            .param("keyword", "接口规范").header("token", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[*].title", hasItem("T651_接口规范_发布")))
                    .andExpect(jsonPath("$.data[*].title", not(hasItem("T651_接口规范_草稿"))));
        }
        // 创建人可搜到自己的草稿；空间 ADMIN 可见草稿
        mockMvc.perform(get("/admin/kb/work/spaces/" + restrictedSpaceId + "/search")
                        .param("keyword", "接口规范").header("token", editorA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].title", hasItem("T651_接口规范_发布")))
                .andExpect(jsonPath("$.data[*].title", hasItem("T651_接口规范_草稿")));
        mockMvc.perform(get("/admin/kb/work/spaces/" + restrictedSpaceId + "/search")
                        .param("keyword", "接口规范").header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].title", hasItem("T651_接口规范_草稿")));

        // 单篇分享：私有空间只命中共享文档，不泄露未共享标题与草稿
        mockMvc.perform(get("/admin/kb/work/spaces/" + privateSpaceId + "/search")
                        .param("keyword", "接口规范").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].title").value("T651_共享_接口规范"));

        // 无权空间仍 205，不返回任何行
        mockMvc.perform(get("/admin/kb/work/spaces/" + restrictedSpaceId + "/search")
                        .param("keyword", "接口规范").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        // 归档空间读侧仍可搜已发布、草稿隔离不变
        jdbcTemplate.update("UPDATE kb_space SET status = 0 WHERE id = ?", restrictedSpaceId);
        mockMvc.perform(get("/admin/kb/work/spaces/" + restrictedSpaceId + "/search")
                        .param("keyword", "接口规范").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].title", hasItem("T651_接口规范_发布")))
                .andExpect(jsonPath("$.data[*].title", not(hasItem("T651_接口规范_草稿"))));
        mockMvc.perform(get("/admin/kb/work/spaces/" + restrictedSpaceId + "/search")
                        .param("keyword", "接口规范").header("token", editorA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].title", hasItem("T651_接口规范_草稿")));
        // 编辑基线未被搜索影响
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT revision FROM kb_doc WHERE id = ?", Integer.class, sharedDoc));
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

    private long createDoc(String token, long spaceId, String title, String content, int status) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":" + json(title)
                                + ",\"content\":" + json(content) + ",\"status\":" + status + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.data.id") instanceof Number number
                ? number.longValue()
                : Long.parseLong(String.valueOf(JsonPath.read(
                        result.getResponse().getContentAsString(), "$.data.id")));
    }

    private long count(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }

    private static String json(String raw) {
        return "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
