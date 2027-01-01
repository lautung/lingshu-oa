package com.lautung.lingshu.oa.kb;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.kb.image.KbImageStore;
import com.lautung.lingshu.oa.kb.service.KbImageService;
import com.lautung.lingshu.oa.kb.service.KbWorkService;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.kb.KbDocDetailVo;
import com.lautung.lingshu.oa.vo.kb.KbDocUpdateRequest;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #394 文档读写、状态流转、正文消毒与内嵌图片（kb_image）隔离及清理合同测试（ADR 0081）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_kb_doc_img;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({LoginAuthContractTest.InMemoryRedisConfig.class, KbDocAndImageContractTest.ImageStoreConfig.class})
class KbDocAndImageContractTest {

    private static final long ADMIN_USER = 39410L;
    private static final long EDITOR_A = 39411L;
    private static final long EDITOR_B = 39412L;
    private static final long READER = 39413L;

    private static final byte[] PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D
    };

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private KbImageService imageService;

    @Autowired
    private KbWorkService workService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TestKbImageStore imageStore;

    private long spaceId;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't394-admin', 'pwd', '空间管理', 1, 0)", ADMIN_USER);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't394-eda', 'pwd', '编辑甲', 1, 0)", EDITOR_A);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't394-edb', 'pwd', '编辑乙', 1, 0)", EDITOR_B);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't394-reader', 'pwd', '只读员', 1, 0)", READER);

        jdbcTemplate.update("INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                + "VALUES ('T394文档空间', 'RESTRICTED', ?, 1, 0, 0)", ADMIN_USER);
        spaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = 'T394文档空间' AND is_deleted = 0", Long.class);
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
        jdbcTemplate.execute("DELETE FROM kb_image");
        jdbcTemplate.execute("DELETE FROM kb_doc_member");
        jdbcTemplate.execute("DELETE FROM kb_doc_version");
        jdbcTemplate.execute("DELETE FROM kb_doc");
        jdbcTemplate.execute("DELETE FROM kb_space_member");
        jdbcTemplate.execute("DELETE FROM kb_space");
        jdbcTemplate.execute("DELETE FROM sys_user WHERE id IN (39410, 39411, 39412, 39413)");
        imageStore.clear();
    }

    @Test
    void docLifecycleDraftPublishInPlaceEditWithdrawAndDelete() throws Exception {
        String adminToken = authTokens.token(ADMIN_USER, "t394-admin");
        String edAToken = authTokens.token(EDITOR_A, "t394-eda");
        String edBToken = authTokens.token(EDITOR_B, "t394-edb");
        String readerToken = authTokens.token(READER, "t394-reader");

        // 1. 编辑甲新建草稿（status = 0）
        MvcResult createRes = mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":\"架构草稿\",\"content\":\"<p>初稿</p>\",\"status\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(0))
                .andExpect(jsonPath("$.data.myRole").value("EDIT"))
                .andExpect(jsonPath("$.data.updatedByName").value("编辑甲"))
                .andReturn();
        long docId = extractId(createRes);

        // 禁止向 DOC 下挂载子节点
        mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"parentId\":" + docId + ",\"title\":\"非法子目录\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("目标父目录不存在或不是有效目录"));

        // 草稿隔离：编辑乙与只读员不可读取草稿
        mockMvc.perform(get("/admin/kb/work/docs/" + docId).header("token", edBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get("/admin/kb/work/docs/" + docId).header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 2. 草稿发布（0 -> 1，写 publish_time）
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish")
                        .header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.publishTime").isNotEmpty());

        // 发布后只读员可读、编辑乙可原地编辑（保持 status=1，刷新 updated_by）
        mockMvc.perform(get("/admin/kb/work/docs/" + docId).header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.myRole").value("READ"));

        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", edBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + docId + ",\"title\":\"架构定稿\",\"content\":\"<p>协作修订</p>\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.updatedByName").value("编辑乙"));

        // 3. 撤回为草稿（1 -> 0）：非创建人的 EDIT 被拒，创建人或空间 ADMIN 可撤回
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/withdraw")
                        .header("token", edBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/withdraw")
                        .header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(0));

        // 4. 删除：EDIT 不能删他人文档（205），ADMIN 可删任意文档
        mockMvc.perform(delete("/admin/kb/work/docs/" + docId).header("token", edBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        mockMvc.perform(delete("/admin/kb/work/docs/" + docId).header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM kb_doc WHERE id = ?", Integer.class, docId));
    }

    @Test
    void xssSanitizationImageIsolationHijackRejectionAndCleanup() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t394-eda");
        String edBToken = authTokens.token(EDITOR_B, "t394-edb");

        // 禁 SVG 上传
        MockMultipartFile svgFile = new MockMultipartFile(
                "file", "bad.svg", "image/svg+xml", "<svg onload='alert(1)'/>".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/admin/kb/images").file(svgFile).param("spaceId", String.valueOf(spaceId))
                        .header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("图片类型不支持"));

        // 上传合法 PNG
        MockMultipartFile pngFile = new MockMultipartFile("file", "ok.png", "image/png", PNG_BYTES);
        MvcResult uploadRes = mockMvc.perform(multipart("/admin/kb/images").file(pngFile)
                        .param("spaceId", String.valueOf(spaceId))
                        .header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long imgAId = extractId(uploadRes);
        String imgAKey = jdbcTemplate.queryForObject(
                "SELECT object_key FROM kb_image WHERE id = ?", String.class, imgAId);
        assertTrue(imgAKey.startsWith("kb/images/"));
        assertNotNull(imageStore.get(imgAKey));

        // 未绑定图片他人不可读（205），上传人本人可读且带 X-Content-Type-Options: nosniff
        mockMvc.perform(get("/admin/kb/images/" + imgAId).header("token", edBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get("/admin/kb/images/" + imgAId).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().contentType(MediaType.IMAGE_PNG));

        // 创建草稿并注入 XSS 与外链图：写入时剥离危险标签与外链图，只留同源 /admin/kb/images/{id}
        String dirtyHtml = "<p>正文</p><script>alert(1)</script><img src=\"https://evil.test/x.png\"/>"
                + "<img src=\"/admin/kb/images/" + imgAId + "\" onerror=\"alert(1)\"/>";
        MvcResult docARes = mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":\"图文草稿\",\"content\":"
                                + toJsonString(dirtyHtml) + ",\"status\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.content", not(containsString("<script"))))
                .andExpect(jsonPath("$.data.content", not(containsString("evil.test"))))
                .andExpect(jsonPath("$.data.content", not(containsString("onerror"))))
                .andExpect(jsonPath("$.data.content", containsString("/admin/kb/images/" + imgAId)))
                .andReturn();
        long docAId = extractId(docARes);
        assertEquals(docAId, jdbcTemplate.queryForObject(
                "SELECT doc_id FROM kb_image WHERE id = ?", Long.class, imgAId));

        // 草稿图片他人不可读
        mockMvc.perform(get("/admin/kb/images/" + imgAId).header("token", edBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 越权绑定他人文档图片 ID 被 201 拒绝
        mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", edBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":\"盗图测试\",\"content\":\"<img src=\\\"/admin/kb/images/"
                                + imgAId + "\\\"/>\",\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("知识库图片已被其他文档使用"));

        // 孤儿图片超过 24 小时被 @Scheduled cleanupOrphans 清理
        MvcResult orphanRes = mockMvc.perform(multipart("/admin/kb/images").file(pngFile)
                        .param("spaceId", String.valueOf(spaceId))
                        .header("token", edAToken))
                .andExpect(status().isOk())
                .andReturn();
        long orphanId = extractId(orphanRes);
        String orphanKey = jdbcTemplate.queryForObject(
                "SELECT object_key FROM kb_image WHERE id = ?", String.class, orphanId);
        jdbcTemplate.update("UPDATE kb_image SET update_time = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(25 * 3600L)), orphanId);

        imageService.cleanupOrphans();
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kb_image WHERE id = ?", Integer.class, orphanId));
        assertNull(imageStore.get(orphanKey));

        // 删除文档后在 afterCommit 清理绑定 kb_image 行与 S3 对象
        mockMvc.perform(delete("/admin/kb/work/docs/" + docAId).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kb_image WHERE id = ?", Integer.class, imgAId));
        assertNull(imageStore.get(imgAKey));
        assertFalse(imageStore.objects.containsKey(imgAKey));
    }

    /**
     * 被移出空间的作者不能再读自己的草稿（#398 第 14 项）：{@code created_by} 不是独立通行证，
     * 必须同时仍有空间级或文档级角色。
     */
    @Test
    void removedAuthorLosesAccessToOwnDraft() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t394-eda");
        MvcResult createRes = mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":\"将隐藏的草稿\","
                                + "\"content\":\"<p>草稿正文</p>\",\"status\":0}"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long docId = extractId(createRes);

        // 仍在空间内：作者可读。
        mockMvc.perform(get("/admin/kb/work/docs/" + docId).header("token", edAToken))
                .andExpect(jsonPath("$.code").value(200));

        // 移出空间后：草稿不再可读（205），树入口也不再放行。
        jdbcTemplate.update("DELETE FROM kb_space_member WHERE space_id = ? AND target_type = 'USER' "
                + "AND target_id = ?", spaceId, EDITOR_A);
        mockMvc.perform(get("/admin/kb/work/docs/" + docId).header("token", edAToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get("/admin/kb/work/spaces/" + spaceId + "/tree").header("token", edAToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(205));
    }

    /**
     * 图片上传必须带空间或文档归属（#398 第 14 项）：两者都为 null 时拒绝，不能匿名写私有桶。
     */
    @Test
    void uploadingAnImageWithoutSpaceOrDocIsRejected() throws Exception {
        String edAToken = authTokens.token(EDITOR_A, "t394-eda");
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", PNG_BYTES);

        mockMvc.perform(multipart("/admin/kb/images").file(file).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("上传知识库图片必须指定空间或文档"));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM kb_image", Integer.class));
    }

    @Test
    void docSaveAndUpdateRejectOutOfRangeStatusAtValidationBoundary() throws Exception {
        String readerToken = authTokens.token(READER, "t394-reader");
        String edAToken = authTokens.token(EDITOR_A, "t394-eda");

        // 无编辑权限的用户提交越界 status 也会在 @Valid 边界被 201 拒绝（而非 205），证明是 DTO 校验。
        mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", readerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":\"越界状态\",\"status\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档状态不合法"));

        mockMvc.perform(put("/admin/kb/work/docs")
                        .header("token", readerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"title\":\"越界状态\",\"status\":-1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档状态不合法"));

        mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":\"越界状态\",\"status\":-1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档状态不合法"));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM kb_doc", Integer.class));
    }

    @Test
    void invalidDocParentIsRejectedAtValidationBoundaryBeforePermission() throws Exception {
        String readerToken = authTokens.token(READER, "t394-reader");

        // READ 用户提交负 parentId：@Valid 先于权限判定（201 而非 205），且不落库。
        mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", readerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":\"越界父目录\",\"parentId\":-1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("目标父目录不存在或不是有效目录"));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM kb_doc", Integer.class));
    }

    @Test
    void docWritePathsBlockOnSpaceRowLockWithForUpdate() throws Exception {
        long docUpdate = insertDocRow(spaceId, "锁更新标题", "<p>旧正文</p>", 1, EDITOR_A);
        long docPublish = insertDocRow(spaceId, "锁发布标题", "<p>旧正文</p>", 0, EDITOR_A);
        long docWithdraw = insertDocRow(spaceId, "锁撤回头标题", "<p>旧正文</p>", 1, ADMIN_USER);
        long docRemove = insertDocRow(spaceId, "锁删除标题", "<p>旧正文</p>", 1, ADMIN_USER);

        KbDocUpdateRequest updateRequest = new KbDocUpdateRequest();
        updateRequest.setId(docUpdate);
        updateRequest.setTitle("锁更新改标题");
        updateRequest.setContent("<p>锁更新正文</p>");
        KbDocDetailVo updated = ConcurrencyContractSupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "kb_space", spaceId, "updateDoc",
                () -> workService.updateDoc(EDITOR_A, updateRequest));
        assertEquals("锁更新改标题", updated.getTitle());

        KbDocDetailVo published = ConcurrencyContractSupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "kb_space", spaceId, "publishDoc",
                () -> workService.publishDoc(EDITOR_A, docPublish));
        assertEquals(1, published.getStatus());

        KbDocDetailVo withdrawn = ConcurrencyContractSupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "kb_space", spaceId, "withdrawDoc",
                () -> workService.withdrawDoc(ADMIN_USER, docWithdraw));
        assertEquals(0, withdrawn.getStatus());

        ConcurrencyContractSupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "kb_space", spaceId, "removeDoc",
                () -> {
                    workService.removeDoc(ADMIN_USER, docRemove);
                    return null;
                });
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM kb_doc WHERE id = ?", Integer.class, docRemove));
    }

    @Test
    void updateDocWaitsForSpaceLockThenPreservesConcurrentMoveAndWithdraw() throws Exception {
        long targetFolder = insertFolderRow(spaceId, "并发目标目录");
        long docId = insertDocRow(spaceId, "编辑前标题", "<p>编辑前正文</p>", 1, EDITOR_A);
        KbDocUpdateRequest request = new KbDocUpdateRequest();
        request.setId(docId);
        request.setTitle("编辑后标题");
        request.setContent("<p>编辑后正文</p>");

        KbDocDetailVo result = whileSpaceLocked(spaceId,
                () -> jdbcTemplate.update(
                        "UPDATE kb_doc SET parent_id = ?, ancestors = ?, status = 0, publish_time = NULL "
                                + "WHERE id = ?", targetFolder, ",0," + targetFolder + ",", docId),
                () -> workService.updateDoc(EDITOR_A, request),
                "updateDoc");

        assertEquals("编辑后标题", result.getTitle());
        assertEquals("<p>编辑后正文</p>", result.getContent());
        assertEquals(targetFolder, result.getParentId());
        assertEquals(0, result.getStatus());
        assertEquals("编辑后标题", jdbcTemplate.queryForObject(
                "SELECT title FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals("<p>编辑后正文</p>", jdbcTemplate.queryForObject(
                "SELECT content FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals(targetFolder, jdbcTemplate.queryForObject(
                "SELECT parent_id FROM kb_doc WHERE id = ?", Long.class, docId));
        assertEquals(",0," + targetFolder + ",", jdbcTemplate.queryForObject(
                "SELECT ancestors FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM kb_doc WHERE id = ?", Integer.class, docId));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT publish_time FROM kb_doc WHERE id = ?", Timestamp.class, docId));
    }

    @Test
    void publishDocWaitsForSpaceLockThenPreservesConcurrentEdit() throws Exception {
        long targetFolder = insertFolderRow(spaceId, "发布目标目录");
        long docId = insertDocRow(spaceId, "发布前标题", "<p>发布前正文</p>", 0, EDITOR_A);

        KbDocDetailVo result = whileSpaceLocked(spaceId,
                () -> jdbcTemplate.update(
                        "UPDATE kb_doc SET parent_id = ?, ancestors = ?, title = ?, content = ? WHERE id = ?",
                        targetFolder, ",0," + targetFolder + ",", "并发改标题", "<p>并发正文</p>", docId),
                () -> workService.publishDoc(EDITOR_A, docId),
                "publishDoc");

        assertEquals(1, result.getStatus());
        assertNotNull(result.getPublishTime());
        assertEquals("并发改标题", result.getTitle());
        assertEquals("<p>并发正文</p>", result.getContent());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM kb_doc WHERE id = ?", Integer.class, docId));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT publish_time FROM kb_doc WHERE id = ?", Timestamp.class, docId));
        assertEquals(EDITOR_A, jdbcTemplate.queryForObject(
                "SELECT updated_by FROM kb_doc WHERE id = ?", Long.class, docId));
        assertEquals("并发改标题", jdbcTemplate.queryForObject(
                "SELECT title FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals("<p>并发正文</p>", jdbcTemplate.queryForObject(
                "SELECT content FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals(targetFolder, jdbcTemplate.queryForObject(
                "SELECT parent_id FROM kb_doc WHERE id = ?", Long.class, docId));
        assertEquals(",0," + targetFolder + ",", jdbcTemplate.queryForObject(
                "SELECT ancestors FROM kb_doc WHERE id = ?", String.class, docId));
    }

    @Test
    void withdrawDocWaitsForSpaceLockThenPreservesConcurrentEdit() throws Exception {
        long targetFolder = insertFolderRow(spaceId, "撤回目标目录");
        long docId = insertDocRow(spaceId, "撤回前标题", "<p>撤回前正文</p>", 1, ADMIN_USER);

        KbDocDetailVo result = whileSpaceLocked(spaceId,
                () -> jdbcTemplate.update(
                        "UPDATE kb_doc SET parent_id = ?, ancestors = ?, title = ?, content = ? WHERE id = ?",
                        targetFolder, ",0," + targetFolder + ",", "并发改标题", "<p>并发正文</p>", docId),
                () -> workService.withdrawDoc(ADMIN_USER, docId),
                "withdrawDoc");

        assertEquals(0, result.getStatus());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM kb_doc WHERE id = ?", Integer.class, docId));
        assertEquals(ADMIN_USER, jdbcTemplate.queryForObject(
                "SELECT updated_by FROM kb_doc WHERE id = ?", Long.class, docId));
        assertEquals("并发改标题", jdbcTemplate.queryForObject(
                "SELECT title FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals("<p>并发正文</p>", jdbcTemplate.queryForObject(
                "SELECT content FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals(targetFolder, jdbcTemplate.queryForObject(
                "SELECT parent_id FROM kb_doc WHERE id = ?", Long.class, docId));
        assertEquals(",0," + targetFolder + ",", jdbcTemplate.queryForObject(
                "SELECT ancestors FROM kb_doc WHERE id = ?", String.class, docId));
    }

    @Test
    void concurrentRemoveDocAllowsOneSuccessAndRejectsOthersAsNotFound() throws Exception {
        long docId = insertDocRow(spaceId, "并发删标题", "<p>正文</p>", 1, ADMIN_USER);

        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(
                2, () -> workService.removeDoc(ADMIN_USER, docId));

        int succeeded = 0;
        int rejected = 0;
        for (Throwable error : errors) {
            if (error == null) {
                succeeded++;
            } else if (error instanceof BusinessException business
                    && business.getCode() == 201
                    && "文档不存在".equals(business.getMessage())) {
                rejected++;
            } else {
                throw new AssertionError("并发删除文档出现意外异常", error);
            }
        }
        assertEquals(1, succeeded);
        assertEquals(1, rejected);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM kb_doc WHERE id = ?", Integer.class, docId));
    }

    private long insertDocRow(long targetSpaceId, String title, String content, int status,
                              long createdBy) {
        jdbcTemplate.update("INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, "
                        + "content, status, sort_no, created_by, updated_by, is_deleted) "
                        + "VALUES (?, 0, ',0,', 'DOC', ?, ?, ?, 0, ?, ?, 0)",
                targetSpaceId, title, content, status, createdBy, createdBy);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM kb_doc WHERE space_id = ? AND title = ? AND is_deleted = 0",
                Long.class, targetSpaceId, title);
    }

    private long insertFolderRow(long targetSpaceId, String title) {
        jdbcTemplate.update("INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, "
                        + "status, sort_no, created_by, updated_by, is_deleted) "
                        + "VALUES (?, 0, ',0,', 'FOLDER', ?, 1, 0, ?, ?, 0)",
                targetSpaceId, title, ADMIN_USER, ADMIN_USER);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM kb_doc WHERE space_id = ? AND title = ? AND is_deleted = 0",
                Long.class, targetSpaceId, title);
    }

    /**
     * 在另一事务持有 kb_space 行锁期间起跑 {@code action}，先确认它阻塞在空间行 {@code FOR UPDATE}
     * 上（获锁前无非锁读），再由持锁事务执行 {@code concurrentChange} 并提交，最后返回动作结果。
     */
    private <T> T whileSpaceLocked(long targetSpaceId, Runnable concurrentChange,
                                   Supplier<T> action, String subject) throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = pool.submit(() -> transaction.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject(
                        "SELECT id FROM kb_space WHERE id = ? FOR UPDATE", Long.class, targetSpaceId);
                locked.countDown();
                ConcurrencyContractSupport.await(proceed);
                concurrentChange.run();
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS), "空间行锁未持有");
            Future<T> actor = pool.submit(action::get);
            String waiting = ConcurrencyContractSupport.awaitBlockedStatement(
                    jdbcTemplate, "KB_SPACE", subject);
            assertTrue(waiting.toUpperCase(Locale.ROOT).contains("FOR UPDATE"),
                    subject + " 首条 DB 语句应锁空间行: " + waiting);
            proceed.countDown();
            holder.get(10, TimeUnit.SECONDS);
            return actor.get(20, TimeUnit.SECONDS);
        } finally {
            proceed.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private long extractId(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        Object rawId = JsonPath.read(body, "$.data.id");
        return Long.parseLong(rawId.toString());
    }

    private String toJsonString(String raw) {
        return "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    @TestConfiguration
    static class ImageStoreConfig {

        @Bean
        @Primary
        TestKbImageStore testKbImageStore() {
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
