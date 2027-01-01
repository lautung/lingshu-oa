package com.lautung.lingshu.oa.kb;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.kb.image.KbImageStore;
import com.lautung.lingshu.oa.model.kb.KbBusinessTypes;
import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.process.attachment.AttachmentMapper;
import com.lautung.lingshu.oa.process.attachment.BusinessAttachmentAccessRegistry;
import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #640 T08 / #648 知识文档发布快照、编辑基线并发保护与历史文件生命周期的 HTTP 合同（ADR 0110）。
 *
 * <p>打在公开接缝：建/改/发布文档与版本读面的 HTTP 契约，以及 {@code kb_doc_version}/
 * {@code oa_attachment} 的可见结果；不触达 service 内部。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_kb_version;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({LoginAuthContractTest.InMemoryRedisConfig.class, KbDocVersionContractTest.StoresConfig.class})
class KbDocVersionContractTest {

    private static final long ADMIN_USER = 64810L;
    private static final long EDITOR_A = 64811L;
    private static final long EDITOR_B = 64812L;
    private static final long READER = 64813L;
    private static final long OUTSIDER = 64814L;

    private static final byte[] PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D
    };

    private static final String CONFLICT_MESSAGE = "文档已被他人修改，请对比后再保存";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private AttachmentMapper attachmentMapper;

    @Autowired
    private BusinessAttachmentAccessRegistry businessAccessRegistry;

    @Autowired
    private TestAttachmentObjectStore objectStore;

    @Autowired
    private TestKbImageStore imageStore;

    private long spaceId;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't648-admin', 'pwd', '版本管理', 1, 0)", ADMIN_USER);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't648-eda', 'pwd', '编辑甲', 1, 0)", EDITOR_A);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't648-edb', 'pwd', '编辑乙', 1, 0)", EDITOR_B);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't648-reader', 'pwd', '只读员', 1, 0)", READER);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't648-outsider', 'pwd', '局外人', 1, 0)", OUTSIDER);

        jdbcTemplate.update("INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                + "VALUES ('T648版本空间', 'RESTRICTED', ?, 1, 0, 0)", ADMIN_USER);
        spaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = 'T648版本空间' AND is_deleted = 0", Long.class);
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'ADMIN')", spaceId, ADMIN_USER);
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'EDIT')", spaceId, EDITOR_A);
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'EDIT')", spaceId, EDITOR_B);
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'READ')", spaceId, READER);
    }

    @AfterEach
    void resetFixtures() {
        jdbcTemplate.execute("DELETE FROM kb_chunk");
        jdbcTemplate.execute("DELETE FROM kb_index_outbox");
        jdbcTemplate.execute("DELETE FROM kb_doc_restore_draft");
        jdbcTemplate.update("DELETE FROM oa_attachment");
        jdbcTemplate.execute("DELETE FROM kb_image");
        jdbcTemplate.execute("DELETE FROM kb_doc_member");
        jdbcTemplate.execute("DELETE FROM kb_doc_version");
        jdbcTemplate.execute("DELETE FROM kb_doc");
        jdbcTemplate.execute("DELETE FROM kb_space_member");
        jdbcTemplate.execute("DELETE FROM kb_space");
        jdbcTemplate.execute("DELETE FROM sys_user WHERE id IN (64810, 64811, 64812, 64813, 64814)");
        objectStore.clear();
        imageStore.clear();
    }

    // ---------------------------------------------------------------------
    // 首次发布 V1
    // ---------------------------------------------------------------------

    @Test
    void previewAndCancelLeavePublishedDocAlone() throws Exception {
        String editor = authTokens.token(EDITOR_A, "restore-editor");
        String reader = authTokens.token(READER, "restore-reader");
        long docId = createDoc(editor, 1, "旧版", "<p>旧正文</p>");
        assertEquals(200, codeOf(updateDocRaw(editor, docId, "新版", "<p>新正文</p>", "")));
        String path = "/admin/kb/work/docs/" + docId;
        String restore = path + "/versions/1/restore?baseRevision=2";
        mockMvc.perform(post(restore).header("token", reader)).andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(post(restore).header("token", editor)).andExpect(jsonPath("$.data.source.title").value("旧版"));
        mockMvc.perform(post(restore).header("token", editor)).andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("已有恢复草稿，请刷新后查看"));
        String draft = path + "/restore-draft";
        mockMvc.perform(get(draft).header("token", reader)).andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        MvcResult preview = mockMvc.perform(get(draft).header("token", editor))
                .andExpect(jsonPath("$.data.source.content").value("<p>旧正文</p>")).andReturn();
        String id = com.jayway.jsonpath.JsonPath.read(preview.getResponse().getContentAsString(), "$.data.draftId");
        mockMvc.perform(get(path).header("token", reader)).andExpect(jsonPath("$.data.title").value("新版"));
        mockMvc.perform(post(draft + "/cancel?draftId=" + id).header("token", editor))
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get(draft).header("token", editor)).andExpect(jsonPath("$.data").doesNotExist());
        assertEquals(2, detailRevision(editor, docId));
        assertDocVersionState(docId, 2, 2);
    }

    @Test
    void publishRestoresHistoricalFilesAndRechecksPermission() throws Exception {
        String editor = authTokens.token(EDITOR_A, "restore-editor");
        String reader = authTokens.token(READER, "restore-reader");
        long docId = createDoc(editor, 1, "第一版", "开头");
        String path = "/admin/kb/work/docs/" + docId;
        long image = uploadImage(editor);
        long file = uploadAndComplete(editor, docId, "second.pdf", 32);
        assertEquals(200, codeOf(updateDocRaw(editor, docId, "第二版", img(image), "")));
        mockMvc.perform(delete("/admin/attachments/businesses/kb.doc/" + docId + "/" + file)
                .header("token", editor)).andExpect(jsonPath("$.code").value(200));
        for (int version = 3; version <= 5; version++) {
            assertEquals(200, codeOf(updateDocRaw(editor, docId, "版本" + version, "现行", "")));
        }
        String id = restoreDraft(editor, path, 2, 5);
        mockMvc.perform(get(path).header("token", reader)).andExpect(jsonPath("$.data.currentVersion").value(5));
        String publish = path + "/restore-draft/publish?baseRevision=5&draftId=" + id;
        mockMvc.perform(post(publish).header("token", reader)).andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        jdbcTemplate.update("UPDATE kb_space SET status = 0 WHERE id = ?", spaceId);
        mockMvc.perform(post(publish).header("token", editor)).andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        jdbcTemplate.update("UPDATE kb_space SET status = 1 WHERE id = ?", spaceId);
        jdbcTemplate.update("UPDATE kb_space_member SET role='READ' WHERE target_id=?", EDITOR_A);
        mockMvc.perform(post(publish).header("token", editor)).andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        assertDocVersionState(docId, 5, 5);
        jdbcTemplate.update("UPDATE kb_space_member SET role='EDIT' WHERE target_id=?", EDITOR_A);
        mockMvc.perform(post(publish).header("token", editor)).andExpect(jsonPath("$.code").value(200));
        assertDocVersionState(docId, 6, 6);
        assertEquals(6, detailRevision(editor, docId));
        mockMvc.perform(get(path).header("token", reader)).andExpect(jsonPath("$.data.title").value("第二版"));
        mockMvc.perform(get("/admin/kb/images/" + image).header("token", reader)).andExpect(status().isOk());
        var files = mockMvc.perform(get("/admin/attachments/businesses/kb.doc/" + docId).header("token", reader))
                .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.length()").value(1))
                .andReturn();
        long restored = Long.parseLong(JsonPath.read(files.getResponse().getContentAsString(), "$.data[0].id").toString());
        mockMvc.perform(post("/admin/attachments/businesses/kb.doc/" + docId + "/" + restored + "/download-url")
                .header("token", reader)).andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get(path + "/versions/diff?from=2&to=6").header("token", editor))
                .andExpect(jsonPath("$.data.titleChanged").value(false));
        mockMvc.perform(get(path + "/restore-draft").header("token", editor)).andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void newerAttachmentOrTextCannotBeOverwrittenByPreview() throws Exception {
        String editor = authTokens.token(EDITOR_A, "restore-editor");
        long docId = createDoc(editor, 1, "旧版", "<p>旧正文</p>");
        String path = "/admin/kb/work/docs/" + docId;
        assertEquals(200, codeOf(updateDocRaw(editor, docId, "新版", "新", "")));
        String id = restoreDraft(editor, path, 1, 2);
        uploadAndComplete(editor, docId, "concurrent.pdf", 16);
        String publish = path + "/restore-draft/publish?draftId=" + id + "&baseRevision=";
        mockMvc.perform(post(publish + 2).header("token", editor)).andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(CONFLICT_MESSAGE));
        mockMvc.perform(get(path + "/restore-draft").header("token", editor))
                .andExpect(jsonPath("$.data.currentVersion").value(2))
                .andExpect(jsonPath("$.data.attachmentDiff.added[0].fileName").value("concurrent.pdf"))
                .andExpect(jsonPath("$.data.attachmentDiff.added[0].objectKey").doesNotExist());
        assertEquals(200, codeOf(updateDocRaw(editor, docId, "更新", "更新", "")));
        mockMvc.perform(post(publish + 3).header("token", editor)).andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(CONFLICT_MESSAGE));
        mockMvc.perform(get(path + "/restore-draft").header("token", editor))
                .andExpect(jsonPath("$.data.draftId").value(id));
        assertDocVersionState(docId, 3, 3);
    }

    private String restoreDraft(String token, String path, int version, int revision) throws Exception {
        MvcResult result = mockMvc.perform(post(path + "/versions/" + version + "/restore?baseRevision=" + revision)
                .header("token", token)).andExpect(jsonPath("$.code").value(200)).andReturn();
        return com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.data.draftId");
    }

    @Test
    void firstPublishWritesImmutableV1SnapshotAndDetailExposesCurrentVersion() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");

        // 草稿：无版本，current_version 恒 0
        long docId = createDoc(edAToken, 0, "发布快照初稿", "<p>初稿正文</p>");
        assertDocVersionState(docId, 0, 0);
        mockMvc.perform(get("/admin/kb/work/docs/" + docId).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion").value(0))
                .andExpect(jsonPath("$.data.revision").isNumber());

        // 首次发布：V1 快照落库，标题/正文/编辑人/发布时间/摘要齐全，current_version=1
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.currentVersion").value(1));
        assertDocVersionState(docId, 1, 1);

        Map<String, Object> v1 = versionRow(docId, 1);
        assertEquals("发布快照初稿", v1.get("title"));
        assertEquals("<p>初稿正文</p>", v1.get("content"));
        assertEquals(EDITOR_A, ((Number) v1.get("editor_id")).longValue());
        assertNotNull(v1.get("publish_time"));
        assertEquals(64, ((String) v1.get("content_digest")).length());
        assertEquals("[]", v1.get("image_ids"));
        assertEquals("[]", v1.get("attachment_ids"));
    }

    @Test
    void creatingDocAsPublishedWritesV1Immediately() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");

        long docId = createDoc(edAToken, 1, "直接发布", "<p>直接发布正文</p>");
        assertDocVersionState(docId, 1, 1);
        Map<String, Object> v1 = versionRow(docId, 1);
        assertEquals("直接发布", v1.get("title"));
        assertEquals("<p>直接发布正文</p>", v1.get("content"));
    }

    // ---------------------------------------------------------------------
    // 变化递增 / 不变不增 / 草稿·移动·协作者不增
    // ---------------------------------------------------------------------

    @Test
    void publishedDocChangeWritesNextVersionAndUnchangedSaveOrRepublishDoesNot() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        String edBToken = authTokens.token(EDITOR_B, "t648-edb");
        long docId = createDoc(edAToken, 1, "V1标题", "<p>V1正文</p>");
        assertDocVersionState(docId, 1, 1);

        // 已发布原地编辑：标题变化 → V2（status 保持 1）
        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", edBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + docId + ",\"title\":\"V2标题\",\"content\":\"<p>V1正文</p>\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.currentVersion").value(2));
        assertDocVersionState(docId, 2, 2);
        Map<String, Object> v2 = versionRow(docId, 2);
        assertEquals("V2标题", v2.get("title"));
        assertEquals(EDITOR_B, ((Number) v2.get("editor_id")).longValue());
        assertEquals("V1标题", versionRow(docId, 1).get("title"));

        // 内容未变再保存：不增版
        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + docId + ",\"title\":\"V2标题\",\"content\":\"<p>V1正文</p>\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion").value(2));
        assertDocVersionState(docId, 2, 2);

        // 对已发布文档重复发布：摘要相同，不增版
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion").value(2));
        assertDocVersionState(docId, 2, 2);
    }

    @Test
    void draftSavesMovesAndCollaboratorChangesDoNotCreateVersions() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        long folderId = createFolder(edAToken, "移动目标目录");
        long docId = createDoc(edAToken, 0, "草稿标题", "<p>草稿一稿</p>");

        // 反复保存草稿：不增版，current_version 恒 0
        updateDocRaw(edAToken, docId, "草稿标题", "<p>草稿二稿</p>", "");
        updateDocRaw(edAToken, docId, "草稿标题二", "<p>草稿三稿</p>", "");
        assertDocVersionState(docId, 0, 0);

        // 移动目录：不增版
        mockMvc.perform(put("/admin/kb/work/nodes/" + docId + "/move")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + folderId + ",\"sortNo\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertDocVersionState(docId, 0, 0);

        // 调整协作者：不增版
        mockMvc.perform(put("/admin/kb/work/docs/" + docId + "/members")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":" + READER + ",\"role\":\"READ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertDocVersionState(docId, 0, 0);

        // 已发布文档上移动 / 协作者变更同样不增版
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion").value(1));
        mockMvc.perform(put("/admin/kb/work/nodes/" + docId + "/move")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":0,\"sortNo\":0}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/admin/kb/work/docs/" + docId + "/members")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":" + READER + ",\"role\":\"EDIT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertDocVersionState(docId, 1, 1);
    }

    @Test
    void withdrawThenRepublishCreatesVersionOnlyWhenContentChanged() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        long docId = createDoc(edAToken, 1, "撤回前", "<p>撤回前正文</p>");
        assertDocVersionState(docId, 1, 1);

        // �回 → 不变再发布：不增版
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/withdraw").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(0))
                .andExpect(jsonPath("$.data.currentVersion").value(1));
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion").value(1));
        assertDocVersionState(docId, 1, 1);

        // 撤回后编辑草稿（status 保持 0）→ 不增版；再发布 → V2
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/withdraw").header("token", edAToken))
                .andExpect(status().isOk());
        MvcResult draftEdit = updateDocRaw(edAToken, docId, "撤回后", "<p>撤回后正文</p>", "");
        assertEquals(200, codeOf(draftEdit));
        assertEquals(0, JsonPath.<Integer>read(draftEdit.getResponse().getContentAsString(), "$.data.status"));
        assertDocVersionState(docId, 1, 1);
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion").value(2));
        assertDocVersionState(docId, 2, 2);
        assertEquals("撤回后", versionRow(docId, 2).get("title"));
    }

    // ---------------------------------------------------------------------
    // 编辑基线 CAS（D3）
    // ---------------------------------------------------------------------

    @Test
    void staleBaseRevisionIsRejectedWithoutWritingAnythingAndOmitsKeepOldBehavior() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        String edBToken = authTokens.token(EDITOR_B, "t648-edb");
        long docId = createDoc(edAToken, 1, "并发标题", "<p>并发正文</p>");
        int base = detailRevision(edAToken, docId);

        // 编辑乙带着最新基线保存：成功，基线 +1
        MvcResult ok = updateDocRaw(edBToken, docId, "乙的修改", "<p>乙的正文</p>", ",\"baseRevision\":" + base);
        assertEquals(200, codeOf(ok));
        assertEquals(base + 1, detailRevision(edAToken, docId));

        // 编辑甲拿着过期基线保存：201 命名拒绝，且不写任何列（标题/正文/基线/版本都停在乙的结果）
        MvcResult conflict = updateDocRaw(edAToken, docId, "甲的修改", "<p>甲的正文</p>", ",\"baseRevision\":" + base);
        assertEquals(201, codeOf(conflict));
        assertEquals(CONFLICT_MESSAGE,
                JsonPath.<String>read(conflict.getResponse().getContentAsString(), "$.message"));
        assertEquals("乙的修改", jdbcTemplate.queryForObject(
                "SELECT title FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals("<p>乙的正文</p>", jdbcTemplate.queryForObject(
                "SELECT content FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals(base + 1, detailRevision(edAToken, docId));
        assertEquals(2, versionCount(docId));

        // 不带 baseRevision（旧客户端 / API 测试）：保持今天行为，照常覆盖
        MvcResult legacy = updateDocRaw(edAToken, docId, "旧客户端", "<p>旧客户端正文</p>", "");
        assertEquals(200, codeOf(legacy));
        assertEquals("旧客户端", jdbcTemplate.queryForObject(
                "SELECT title FROM kb_doc WHERE id = ?", String.class, docId));
    }

    @Test
    void revisionAdvancesOnContentWritesPublishAndWithdrawButNotOnMoveOrCollaborators() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        long folderId = createFolder(edAToken, "基线目标目录");
        long docId = createDoc(edAToken, 0, "基线", "<p>基线</p>");
        int created = detailRevision(edAToken, docId);
        assertEquals(1, created);

        updateDocRaw(edAToken, docId, "基线", "<p>基线二</p>", "");
        assertEquals(created + 1, detailRevision(edAToken, docId));

        mockMvc.perform(put("/admin/kb/work/nodes/" + docId + "/move")
                .header("token", edAToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetParentId\":" + folderId + ",\"sortNo\":0}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/admin/kb/work/docs/" + docId + "/members")
                .header("token", edAToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetType\":\"USER\",\"targetId\":" + READER + ",\"role\":\"READ\"}"))
                .andExpect(status().isOk());
        assertEquals(created + 1, detailRevision(edAToken, docId), "移动与协作者变更不推进编辑基线");

        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk());
        assertEquals(created + 2, detailRevision(edAToken, docId));
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/withdraw").header("token", edAToken))
                .andExpect(status().isOk());
        assertEquals(created + 3, detailRevision(edAToken, docId));
    }

    // ---------------------------------------------------------------------
    // 历史文件生命周期（D4）
    // ---------------------------------------------------------------------

    @Test
    void imageReferencedByAVersionStaysBoundAndReadableAfterRemovalFromCurrentContent() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        String readerToken = authTokens.token(READER, "t648-reader");
        long imageId = uploadImage(edAToken);
        String objectKey = jdbcTemplate.queryForObject(
                "SELECT object_key FROM kb_image WHERE id = ?", String.class, imageId);

        long docId = createDoc(edAToken, 1, "图文", "<p>图</p><img src=\"/admin/kb/images/" + imageId + "\"/>");
        assertEquals("[" + imageId + "]", versionRow(docId, 1).get("image_ids"));

        // 当前正文移除图片 → V2 不再引用；V1 仍引用，图片保持绑定在本文档上（不解绑成孤儿）
        MvcResult removed = updateDocRaw(edAToken, docId, "图文", "<p>无图</p>", "");
        assertEquals(200, codeOf(removed));
        assertDocVersionState(docId, 2, 2);
        assertEquals("[]", versionRow(docId, 2).get("image_ids"));
        assertEquals(docId, jdbcTemplate.queryForObject(
                "SELECT doc_id FROM kb_image WHERE id = ?", Long.class, imageId),
                "被历史版本引用的图片不得解绑");
        // 历史版本里的 <img>：图片仍绑定在文档上，但不再被当前正文引用 → 属历史内容（D17），
        // 文档可读之外还要求有效角色 ≥ EDIT。只读用户只能拿到当前正文引用的图片。
        mockMvc.perform(get("/admin/kb/images/" + imageId).header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        // 成功读图返回的是二进制图片本体（不是 JSON 信封）
        mockMvc.perform(get("/admin/kb/images/" + imageId).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG));
        assertNotNull(imageStore.get(objectKey));

        // 删除文档 = 全部版本不可见：图片行与对象照旧清理（cleanupOrphans/deleteForDoc 语义不变）
        mockMvc.perform(delete("/admin/kb/work/docs/" + docId).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kb_image WHERE id = ?", Integer.class, imageId));
        assertNull(imageStore.get(objectKey));
    }

    @Test
    void historyOnlyImageRequiresEditRoleWhileCurrentContentImageStaysReadableForReaders() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        String readerToken = authTokens.token(READER, "t648-reader");
        long currentImg = uploadImage(edAToken);
        long historyImg = uploadImage(edAToken);
        long docId = createDoc(edAToken, 1, "图文鉴权", "<p>图</p>" + img(currentImg) + img(historyImg));
        // 当前正文移除 historyImg：V1 仍引用它（绑过就不解绑），当前正文只剩 currentImg
        assertEquals(200, codeOf(updateDocRaw(edAToken, docId, "图文鉴权", "<p>图</p>" + img(currentImg), "")));
        assertDocVersionState(docId, 2, 2);
        assertEquals(docId, jdbcTemplate.queryForObject(
                "SELECT doc_id FROM kb_image WHERE id = ?", Long.class, historyImg));

        // 只读用户：当前正文引用的图照旧可读（文档可读即可，返回图片本体）；仅历史引用的图属历史内容 → 205
        mockMvc.perform(get("/admin/kb/images/" + currentImg).header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG));
        mockMvc.perform(get("/admin/kb/images/" + historyImg).header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        // 编辑者：两张图都可读
        for (long imageId : List.of(currentImg, historyImg)) {
            mockMvc.perform(get("/admin/kb/images/" + imageId).header("token", edAToken))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(MediaType.IMAGE_PNG));
        }

        // 归档空间对所有人降级为 READ：编辑者也只能拿到当前正文引用的图，仅历史引用的图 205
        jdbcTemplate.update("UPDATE kb_space SET status = 0 WHERE id = ?", spaceId);
        mockMvc.perform(get("/admin/kb/images/" + currentImg).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG));
        mockMvc.perform(get("/admin/kb/images/" + historyImg).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        jdbcTemplate.update("UPDATE kb_space SET status = 1 WHERE id = ?", spaceId);

        // 撤权：移除编辑者的空间成员后（RESTRICTED 空间不再可见）→ 仅历史引用的图 205（每次按当前权限判定）
        jdbcTemplate.update("DELETE FROM kb_space_member WHERE space_id = ? AND target_id = ?", spaceId, EDITOR_A);
        mockMvc.perform(get("/admin/kb/images/" + historyImg).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
    }

    @Test
    void unpublishedDocStillUnbindsRemovedImagesLikeBefore() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        long imageId = uploadImage(edAToken);
        long docId = createDoc(edAToken, 0, "草稿图", "<p>图</p><img src=\"/admin/kb/images/" + imageId + "\"/>");
        assertEquals(docId, jdbcTemplate.queryForObject(
                "SELECT doc_id FROM kb_image WHERE id = ?", Long.class, imageId));

        updateDocRaw(edAToken, docId, "草稿图", "<p>无图</p>", "");
        // 从未发布过的文档没有版本引用：行为与今天一致，移除即解绑
        assertNull(jdbcTemplate.queryForObject(
                "SELECT doc_id FROM kb_image WHERE id = ?", Long.class, imageId));
    }

    @Test
    void attachmentRowsAreCopiedToTheVersionAndObjectSurvivesUntilEveryReferenceIsGone() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        long docId = createDoc(edAToken, 0, "带附件", "<p>正文</p>");
        long attachmentId = uploadAndComplete(edAToken, docId, "file-1.pdf", 32);
        String objectKey = attachmentMapper.selectById(attachmentId).getObjectKey();
        assertTrue(objectStore.contains(objectKey));

        // 发布 → V1：当前 kb.doc 附件行复制为版本自有行（同 object_key、新 storage_id、ATTACHED）
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion").value(1));
        long versionId = versionRowId(docId, 1);
        Attachment copiedRow = attachmentMapper.selectById(versionAttachmentId(versionId));
        assertEquals(KbBusinessTypes.KB_DOC_VERSION, copiedRow.getBusinessType());
        assertEquals(versionId, copiedRow.getBusinessId());
        assertEquals(Attachment.ATTACHED, copiedRow.getStatus());
        assertEquals(objectKey, copiedRow.getObjectKey());
        assertNotNull(copiedRow.getStorageId());
        assertNotEquals(attachmentMapper.selectById(attachmentId).getStorageId(), copiedRow.getStorageId());
        assertEquals("[" + attachmentId + "]", versionRow(docId, 1).get("attachment_ids"));

        // 当前文档移除附件：kb.doc 行 DELETED，对象因版本行仍在而保留（跨版本复用文件）
        mockMvc.perform(delete("/admin/attachments/businesses/kb.doc/" + docId + "/" + attachmentId)
                        .header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(Attachment.DELETED, attachmentMapper.selectById(attachmentId).getStatus());
        assertTrue(objectStore.contains(objectKey), "历史版本仍引用的对象不得物理删除");
        assertEquals(Attachment.ATTACHED, attachmentMapper.selectById(versionAttachmentId(versionId)).getStatus());

        // 删除文档：kb.doc 与 kb.doc.version 两类行都置 DELETED，引用计数归零后对象物理删除；版本行保留
        mockMvc.perform(delete("/admin/kb/work/docs/" + docId).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(Attachment.DELETED, attachmentMapper.selectById(versionAttachmentId(versionId)).getStatus());
        assertFalse(objectStore.contains(objectKey));
        assertEquals(1, versionCount(docId), "版本行保留不可见，不物理删除");
    }

    @Test
    void versionAttachmentDownloadRequiresDocumentReadPlusEditRoleAndUploadIsAlwaysRefused() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        String edBToken = authTokens.token(EDITOR_B, "t648-edb");
        String readerToken = authTokens.token(READER, "t648-reader");
        String outsiderToken = authTokens.token(OUTSIDER, "t648-outsider");
        assertTrue(businessAccessRegistry.registeredTypes().contains(KbBusinessTypes.KB_DOC_VERSION));

        long docId = createDoc(edAToken, 0, "附件鉴权", "<p>正文</p>");
        uploadAndComplete(edAToken, docId, "auth.pdf", 16);
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk());
        long versionId = versionRowId(docId, 1);
        long copiedId = versionAttachmentId(versionId);
        String base = "/admin/attachments/businesses/" + KbBusinessTypes.KB_DOC_VERSION + "/" + versionId + "/";

        // 只读用户能读文档但不能拿历史附件；局外人 205；编辑角色 200
        mockMvc.perform(post(base + copiedId + "/download-url").header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(post(base + copiedId + "/download-url").header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(post(base + copiedId + "/download-url").header("token", edBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.downloadUrl").isNotEmpty());

        // 版本附件永远不可上传 / 移除：canUpload 恒拒
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessType\":\"kb.doc.version\",\"businessId\":" + versionId
                                + ",\"fileName\":\"x.pdf\",\"contentType\":\"application/pdf\",\"sizeBytes\":8}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(delete(base + copiedId).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        // 删除文档后版本不可见：历史附件下载随即 205，版本行保留
        mockMvc.perform(delete("/admin/kb/work/docs/" + docId).header("token", edAToken))
                .andExpect(status().isOk());
        mockMvc.perform(post(base + copiedId + "/download-url").header("token", edBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        assertEquals(1, versionCount(docId));
    }

    @Test
    void historyAttachmentDownloadIsReAuthorizedOnEveryRequestAndNeverSignedAfterAccessIsLost() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        String edBToken = authTokens.token(EDITOR_B, "t648-edb");
        long docId = createDoc(edAToken, 0, "历史附件重新鉴权", "<p>正文</p>");
        uploadAndComplete(edAToken, docId, "history.pdf", 24);
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk());
        long versionId = versionRowId(docId, 1);
        String download = "/admin/attachments/businesses/" + KbBusinessTypes.KB_DOC_VERSION + "/"
                + versionId + "/" + versionAttachmentId(versionId) + "/download-url";

        // 先证明有权限时确实会签发（否则后面的「零签发」恒真、没有判别力）
        int baseline = objectStore.downloadGrantCount();
        mockMvc.perform(post(download).header("token", edBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.downloadUrl").isNotEmpty());
        assertEquals(baseline + 1, objectStore.downloadGrantCount(), "有权限时必须真的签发一次");

        // 撤权 1：移除编辑乙的空间成员 → 205 且不签发
        jdbcTemplate.update("DELETE FROM kb_space_member WHERE space_id = ? AND target_id = ?", spaceId, EDITOR_B);
        assertDownloadRefusedWithoutSigning(edBToken, download);

        // 撤权 2：通过单篇分享重新给编辑乙 EDIT，再删掉该文档协作者 → 205 且不签发
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'EDIT')", spaceId, EDITOR_B);
        jdbcTemplate.update("DELETE FROM kb_doc_member WHERE doc_id = ?", docId);
        mockMvc.perform(put("/admin/kb/work/docs/" + docId + "/members")
                        .header("token", edAToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":" + EDITOR_B + ",\"role\":\"EDIT\"}"))
                .andExpect(status().isOk());
        jdbcTemplate.update("DELETE FROM kb_space_member WHERE space_id = ? AND target_id = ?", spaceId, EDITOR_B);
        mockMvc.perform(post(download).header("token", edBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        jdbcTemplate.update("DELETE FROM kb_doc_member WHERE doc_id = ?", docId);
        assertDownloadRefusedWithoutSigning(edBToken, download);

        // 归档：空间对所有人降级为 READ → 205 且不签发（管理 admin 也不行）
        String adminToken = authTokens.token(ADMIN_USER, "t648-admin");
        mockMvc.perform(post(download).header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, jdbcTemplate.update("UPDATE kb_space SET status = 0 WHERE id = ?", spaceId));
        assertDownloadRefusedWithoutSigning(adminToken, download);
        jdbcTemplate.update("UPDATE kb_space SET status = 1 WHERE id = ?", spaceId);

        // 删除文档：版本不可见 → 205 且不签发；版本行保留
        mockMvc.perform(delete("/admin/kb/work/docs/" + docId).header("token", edAToken))
                .andExpect(status().isOk());
        assertDownloadRefusedWithoutSigning(edAToken, download);
        assertEquals(1, versionCount(docId));
    }

    private void assertDownloadRefusedWithoutSigning(String token, String download) throws Exception {
        int before = objectStore.downloadGrantCount();
        mockMvc.perform(post(download).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"))
                .andExpect(jsonPath("$.data").doesNotExist());
        assertEquals(before, objectStore.downloadGrantCount(), "被拒绝的下载不得签发预签名 URL");
    }

    @Test
    void versionContentIsReturnedAsSanitizedAndNeverCarriesScriptMarkup() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        // 直接往版本表塞一段未消毒的历史内容（模拟迁移回填 / 早期写入），读面必须按消毒后原样返回
        long docId = createDoc(edAToken, 1, "历史消毒", "<p>干净正文</p>");
        jdbcTemplate.update("UPDATE kb_doc_version SET content = ? WHERE doc_id = ? AND version_no = 1",
                "<p>历史正文</p><script>alert(1)</script><img src=\"/admin/kb/images/1\" onerror=\"alert(2)\"/>"
                        + "<a href=\"javascript:alert(3)\">链接</a>", docId);

        MvcResult result = mockMvc.perform(get("/admin/kb/work/docs/" + docId + "/versions/1").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("历史消毒"))
                .andReturn();
        String body = result.getResponse().getContentAsString();
        assertFalse(body.contains("<script"), "版本正文不得回传 <script");
        assertFalse(body.contains("onerror"), "版本正文不得回传 onerror");
        assertFalse(body.contains("javascript:"), "版本正文不得回传 javascript: 链接");
        assertTrue(body.contains("历史正文"), "正文文字本身要原样保留");
        // 原始行未被读面改动：读面只做输出消毒，不改不可变快照
        assertTrue(jdbcTemplate.queryForObject(
                "SELECT content FROM kb_doc_version WHERE doc_id = ? AND version_no = 1", String.class, docId)
                .contains("<script"));
    }

    // ---------------------------------------------------------------------
    // 版本读面（D7）
    // ---------------------------------------------------------------------

    @Test
    void versionListAndDetailRequireDocumentReadPlusEditRole() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        String readerToken = authTokens.token(READER, "t648-reader");
        String outsiderToken = authTokens.token(OUTSIDER, "t648-outsider");
        String adminToken = authTokens.token(ADMIN_USER, "t648-admin");
        long docId = createDoc(edAToken, 1, "V1标题", "<p>V1正文</p>");
        updateDocRaw(edAToken, docId, "V2标题", "<p>V2正文</p>", "");
        String versions = "/admin/kb/work/docs/" + docId + "/versions";

        // 列表：最新在前，版本号 / 编辑人 / 时间 / 变更说明 / digest 有无 / 标题；不回传正文
        mockMvc.perform(get(versions).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].versionNo").value(2))
                .andExpect(jsonPath("$.data[0].editorName").value("编辑甲"))
                .andExpect(jsonPath("$.data[0].publishTime").isNotEmpty())
                .andExpect(jsonPath("$.data[0].hasDigest").value(true))
                .andExpect(jsonPath("$.data[0].title").value("V2标题"))
                .andExpect(jsonPath("$.data[0].content").doesNotExist())
                .andExpect(jsonPath("$.data[1].versionNo").value(1));

        // 详情：标题 / 正文 / 图片 id / 附件 id / 编辑人
        mockMvc.perform(get(versions + "/1").header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.versionNo").value(1))
                .andExpect(jsonPath("$.data.title").value("V1标题"))
                .andExpect(jsonPath("$.data.content").value("<p>V1正文</p>"))
                .andExpect(jsonPath("$.data.imageIds").isArray())
                .andExpect(jsonPath("$.data.imageIds.length()").value(0))
                .andExpect(jsonPath("$.data.editorName").value("编辑甲"));

        // 只读用户与局外人 205；文档不存在 201；版本不存在 201
        for (String denied : List.of(readerToken, outsiderToken)) {
            mockMvc.perform(get(versions).header("token", denied))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(205))
                    .andExpect(jsonPath("$.message").value("没有操作权限"));
            mockMvc.perform(get(versions + "/1").header("token", denied))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(205))
                    .andExpect(jsonPath("$.message").value("没有操作权限"));
        }
        mockMvc.perform(get("/admin/kb/work/docs/99999901/versions").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档不存在"));
        mockMvc.perform(get(versions + "/9").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档版本不存在"));

        // 归档空间对所有人降级为只读：历史版本 205
        jdbcTemplate.update("UPDATE kb_space SET status = 0 WHERE id = ?", spaceId);
        mockMvc.perform(get(versions).header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        jdbcTemplate.update("UPDATE kb_space SET status = 1 WHERE id = ?", spaceId);

        // 草稿隔离同样约束历史：撤回为草稿后，空间 READ 成员 205，创建人仍可查
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/withdraw").header("token", edAToken))
                .andExpect(status().isOk());
        mockMvc.perform(get(versions).header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get(versions).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(2));

        // 删除后版本不可见：版本行保留，读面 201 且不泄露标题
        mockMvc.perform(delete("/admin/kb/work/docs/" + docId).header("token", edAToken))
                .andExpect(status().isOk());
        assertEquals(2, versionCount(docId));
        MvcResult gone = mockMvc.perform(get(versions).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档不存在"))
                .andReturn();
        assertFalse(gone.getResponse().getContentAsString().contains("V1标题"));
    }

    @Test
    void versionDiffReturnsTitleAndBlockLevelTextOperations() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        // 块切分（标题 / 段落 / 列表项）：V1 = [小节, 第一段, 条目甲]，V2 = [小节, 第一段改, 新增段, 条目甲, 条目乙]。
        // 期望值是手工推导的 LCS：公共锚点 小节 / 条目甲 保留为 equal，锚点之间固定「先删后插」。
        long docId = createDoc(edAToken, 1, "旧标题",
                "<h2>小节</h2><p>第一段</p><ul><li>条目甲</li></ul>");
        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + docId + ",\"title\":\"新标题\",\"content\":"
                                + toJsonString("<h2>小节</h2><p>第一段改</p><p>新增段</p><ul><li>条目甲</li><li>条目乙</li></ul>") + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion").value(2));
        String diff = "/admin/kb/work/docs/" + docId + "/versions/diff";

        MvcResult result = mockMvc.perform(get(diff).param("from", "1").param("to", "2").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.fromVersionNo").value(1))
                .andExpect(jsonPath("$.data.toVersionNo").value(2))
                .andExpect(jsonPath("$.data.titleChanged").value(true))
                .andExpect(jsonPath("$.data.fromTitle").value("旧标题"))
                .andExpect(jsonPath("$.data.toTitle").value("新标题"))
                .andExpect(jsonPath("$.data.currentVersionNo").doesNotExist())
                .andReturn();
        assertEquals(List.of(
                        op("equal", "小节"),
                        op("delete", "第一段"),
                        op("insert", "第一段改", "新增段"),
                        op("equal", "条目甲"),
                        op("insert", "条目乙")),
                opsOf(result));

        // 同版本对比：无差异
        mockMvc.perform(get(diff).param("from", "2").param("to", "2").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.titleChanged").value(false))
                .andExpect(jsonPath("$.data.ops.length()").value(1))
                .andExpect(jsonPath("$.data.ops[0].type").value("equal"));
        // 反向对比：增删互换
        assertEquals(List.of(
                        op("equal", "小节"),
                        op("delete", "第一段改", "新增段"),
                        op("insert", "第一段"),
                        op("equal", "条目甲"),
                        op("delete", "条目乙")),
                opsOf(mockMvc.perform(get(diff).param("from", "2").param("to", "1").header("token", edAToken))
                        .andExpect(status().isOk())
                        .andReturn()));

        // 权限与读面同口径：只读 205；版本不存在 201
        mockMvc.perform(get(diff).param("from", "1").param("to", "9").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档版本不存在"));
        mockMvc.perform(get(diff).param("from", "1").param("to", "2")
                        .header("token", authTokens.token(READER, "t648-reader")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
    }

    @Test
    void diffAgainstCurrentComparesLocalDraftWithSavedContentForAnyoneWhoCanRead() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        String readerToken = authTokens.token(READER, "t648-reader");
        long docId = createDoc(edAToken, 1, "线上标题", "<p>第一段</p><p>线上第二段</p>");
        String url = "/admin/kb/work/docs/" + docId + "/versions/diff-against-current";
        String body = "{\"title\":\"本地标题\",\"content\":" + toJsonString("<p>第一段</p><p>本地第二段</p>") + "}";

        // 只读用户能读文档即可对比；回传最新版本号与编辑基线供客户端重提
        MvcResult result = mockMvc.perform(post(url).header("token", readerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.currentVersionNo").value(1))
                .andExpect(jsonPath("$.data.fromVersionNo").value(1))
                .andExpect(jsonPath("$.data.toVersionNo").value(1))
                .andExpect(jsonPath("$.data.revision").value(1))
                .andExpect(jsonPath("$.data.titleChanged").value(true))
                .andExpect(jsonPath("$.data.fromTitle").value("线上标题"))
                .andExpect(jsonPath("$.data.toTitle").value("本地标题"))
                .andReturn();
        assertEquals(List.of(op("equal", "第一段"), op("delete", "线上第二段"), op("insert", "本地第二段")),
                opsOf(result));

        // 无权读者 205；文档不存在 201；校验先于权限（空标题 201）
        mockMvc.perform(post(url).header("token", authTokens.token(OUTSIDER, "t648-outsider"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(post("/admin/kb/work/docs/99999901/versions/diff-against-current")
                        .header("token", edAToken).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档不存在"));
        mockMvc.perform(post(url).header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"\",\"content\":\"<p>x</p>\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档标题不能为空"));
    }

    @Test
    void versionDiffReportsImageAndAttachmentChangesWithEachSidesOwnVersionRows() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t648-eda");
        long keepImg = uploadImage(edAToken);
        long goneImg = uploadImage(edAToken);
        long newImg = uploadImage(edAToken);
        long docId = createDoc(edAToken, 0, "文件差异", "<p>图</p>"
                + img(keepImg) + img(goneImg));
        long keepAtt = uploadAndComplete(edAToken, docId, "keep.pdf", 32);
        long goneAtt = uploadAndComplete(edAToken, docId, "gone.pdf", 16);
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion").value(1));

        // V2：去掉 gone 图与 gone 附件，新增 new 图与 new 附件；keep 两项保留
        mockMvc.perform(delete("/admin/attachments/businesses/kb.doc/" + docId + "/" + goneAtt)
                .header("token", edAToken)).andExpect(status().isOk());
        uploadAndComplete(edAToken, docId, "new.pdf", 48);
        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", edAToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + docId + ",\"title\":\"文件差异\",\"content\":"
                                + toJsonString("<p>图</p>" + img(keepImg) + img(newImg)) + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion").value(2));

        long v1 = versionRowId(docId, 1);
        long v2 = versionRowId(docId, 2);
        MvcResult result = mockMvc.perform(get("/admin/kb/work/docs/" + docId + "/versions/diff")
                        .param("from", "1").param("to", "2").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                // 图片：按 kb_image.id 比较（JSON 反序列化成 Integer，期望值用 int 装箱才类型一致）
                .andExpect(jsonPath("$.data.imageDiff.added").value(contains((int) newImg)))
                .andExpect(jsonPath("$.data.imageDiff.removed").value(contains((int) goneImg)))
                .andExpect(jsonPath("$.data.imageDiff.unchanged").value(contains((int) keepImg)))
                // 附件：按 object_key 判同一文件；项 id 是各版本自有的行 id（不是 kb.doc 行 id）
                .andExpect(jsonPath("$.data.attachmentDiff.added.length()").value(1))
                .andExpect(jsonPath("$.data.attachmentDiff.added[0].fileName").value("new.pdf"))
                .andExpect(jsonPath("$.data.attachmentDiff.added[0].contentType").value("application/pdf"))
                .andExpect(jsonPath("$.data.attachmentDiff.added[0].sizeBytes").value(48))
                .andExpect(jsonPath("$.data.attachmentDiff.removed.length()").value(1))
                .andExpect(jsonPath("$.data.attachmentDiff.removed[0].fileName").value("gone.pdf"))
                .andExpect(jsonPath("$.data.attachmentDiff.removed[0].id").value(versionAttachmentId(v1, "gone.pdf")))
                .andExpect(jsonPath("$.data.attachmentDiff.unchanged.length()").value(1))
                .andExpect(jsonPath("$.data.attachmentDiff.unchanged[0].fileName").value("keep.pdf"))
                .andExpect(jsonPath("$.data.attachmentDiff.unchanged[0].id").value(versionAttachmentId(v2, "keep.pdf")))
                .andExpect(jsonPath("$.data.attachmentDiff.unchanged[0].id").value(not(keepAtt)))
                // 文本 ops 与标题差异形状不变（只增字段）
                .andExpect(jsonPath("$.data.titleChanged").value(false))
                .andExpect(jsonPath("$.data.ops").isArray())
                .andReturn();
        long addedId = Long.parseLong(JsonPath.read(
                result.getResponse().getContentAsString(), "$.data.attachmentDiff.added[0].id").toString());
        assertEquals(versionAttachmentId(v2, "new.pdf"), addedId);
        assertEquals("new.pdf", attachmentMapper.selectById(addedId).getFileName());

        // 「本地草稿 vs 当前内容」冲突对比没有版本附件可比：两个差异字段不下发
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/versions/diff-against-current")
                        .header("token", edAToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"文件差异\",\"content\":\"<p>x</p>\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.imageDiff").doesNotExist())
                .andExpect(jsonPath("$.data.attachmentDiff").doesNotExist());
    }

    private static String img(long imageId) {
        return "<img src=\"/admin/kb/images/" + imageId + "\"/>";
    }

    private long versionAttachmentId(long versionId, String fileName) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM oa_attachment WHERE business_type = ? AND business_id = ? AND file_name = ? AND is_deleted = 0",
                Long.class, KbBusinessTypes.KB_DOC_VERSION, versionId, fileName);
    }

    private static Map<String, Object> op(String type, String... blocks) {
        return Map.of("type", type, "blocks", List.of(blocks));
    }

    private static List<Map<String, Object>> opsOf(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.data.ops");
    }

    private long versionRowId(long docId, int versionNo) {
        return ((Number) versionRow(docId, versionNo).get("id")).longValue();
    }

    private long versionAttachmentId(long versionId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM oa_attachment WHERE business_type = ? AND business_id = ? AND is_deleted = 0",
                Long.class, KbBusinessTypes.KB_DOC_VERSION, versionId);
    }

    private long uploadImage(String token) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", PNG_BYTES);
        MvcResult result = mockMvc.perform(multipart("/admin/kb/images").file(file)
                        .param("spaceId", String.valueOf(spaceId)).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return extractId(result);
    }

    private long uploadAndComplete(String token, long docId, String fileName, int sizeBytes) throws Exception {
        MvcResult grant = mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessType\":\"kb.doc\",\"businessId\":" + docId
                                + ",\"fileName\":\"" + fileName + "\",\"contentType\":\"application/pdf\",\"sizeBytes\":" + sizeBytes + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long attachmentId = Long.parseLong(JsonPath.read(
                grant.getResponse().getContentAsString(), "$.data.attachmentId").toString());
        Attachment pending = attachmentMapper.selectById(attachmentId);
        objectStore.put(pending.getObjectKey(), sizeBytes, "application/pdf");
        mockMvc.perform(post("/admin/attachments/" + attachmentId + "/complete").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return attachmentId;
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    private long createDoc(String token, int status, String title, String content) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":" + toJsonString(title)
                                + ",\"content\":" + toJsonString(content) + ",\"status\":" + status + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return extractId(result);
    }

    private MvcResult updateDocRaw(String token, long docId, String title, String content,
                                   String extraFields) throws Exception {
        String body = "{\"id\":" + docId + ",\"title\":" + toJsonString(title)
                + ",\"content\":" + toJsonString(content) + extraFields + "}";
        return mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    private void assertDocVersionState(long docId, int expectedCurrentVersion, int expectedVersionRows) {
        assertEquals(expectedCurrentVersion, jdbcTemplate.queryForObject(
                "SELECT current_version FROM kb_doc WHERE id = ?", Integer.class, docId));
        assertEquals(expectedVersionRows, versionCount(docId));
    }

    private int versionCount(long docId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kb_doc_version WHERE doc_id = ?", Integer.class, docId);
    }

    private int detailRevision(String token, long docId) throws Exception {
        MvcResult result = mockMvc.perform(get("/admin/kb/work/docs/" + docId).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return JsonPath.<Integer>read(result.getResponse().getContentAsString(), "$.data.revision");
    }

    private long createFolder(String token, String title) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"parentId\":0,\"title\":" + toJsonString(title) + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return extractId(result);
    }

    private Map<String, Object> versionRow(long docId, int versionNo) {
        return jdbcTemplate.queryForMap(
                "SELECT * FROM kb_doc_version WHERE doc_id = ? AND version_no = ?", docId, versionNo);
    }

    private int codeOf(MvcResult result) throws Exception {
        return JsonPath.<Integer>read(result.getResponse().getContentAsString(), "$.code");
    }

    private static String toJsonString(String raw) {
        return "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static long extractId(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        Object rawId = JsonPath.read(body, "$.data.id");
        return Long.parseLong(rawId.toString());
    }

    @TestConfiguration
    static class StoresConfig {

        @Bean
        @Primary
        TestAttachmentObjectStore testKbVersionAttachmentObjectStore() {
            return new TestAttachmentObjectStore();
        }

        @Bean
        @Primary
        TestKbImageStore testKbVersionImageStore() {
            return new TestKbImageStore();
        }
    }

    static class TestKbImageStore implements KbImageStore {

        final Map<String, byte[]> objects = new ConcurrentHashMap<>();

        @Override
        public void put(String objectKey, byte[] content, String contentType) {
            objects.put(objectKey, content.clone());
        }

        @Override
        public byte[] get(String objectKey) {
            return objects.get(objectKey);
        }

        @Override
        public void delete(String objectKey) {
            objects.remove(objectKey);
        }

        void clear() {
            objects.clear();
        }
    }
}
