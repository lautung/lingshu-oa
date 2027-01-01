package com.lautung.lingshu.oa.kb;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #394 {@code kb.doc} 文末独立附件合同测试（ADR 0081 / ADR 0072）：
 * 编辑/读权与草稿隔离、归档只读、单文档 20 个上限拦截、移除与删文档后按引用计数物理删 S3 对象。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_kb_att;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({LoginAuthContractTest.InMemoryRedisConfig.class, KbDocAttachmentContractTest.ObjectStoreConfig.class})
class KbDocAttachmentContractTest {

    private static final long ADMIN_USER = 39420L;
    private static final long EDITOR_A = 39421L;
    private static final long EDITOR_B = 39422L;
    private static final long READER = 39423L;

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

    private long spaceId;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't394-att-admin', 'pwd', '空间管理', 1, 0)", ADMIN_USER);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't394-att-eda', 'pwd', '编辑甲', 1, 0)", EDITOR_A);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't394-att-edb', 'pwd', '编辑乙', 1, 0)", EDITOR_B);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't394-att-reader', 'pwd', '只读员', 1, 0)", READER);

        jdbcTemplate.update("INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                + "VALUES ('T394附件空间', 'RESTRICTED', ?, 1, 0, 0)", ADMIN_USER);
        spaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = 'T394附件空间' AND is_deleted = 0", Long.class);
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
        jdbcTemplate.update("DELETE FROM oa_attachment");
        jdbcTemplate.execute("DELETE FROM kb_image");
        jdbcTemplate.execute("DELETE FROM kb_doc_member");
        jdbcTemplate.execute("DELETE FROM kb_doc_version");
        jdbcTemplate.execute("DELETE FROM kb_doc");
        jdbcTemplate.execute("DELETE FROM kb_space_member");
        jdbcTemplate.execute("DELETE FROM kb_space");
        jdbcTemplate.execute("DELETE FROM sys_user WHERE id IN (39420, 39421, 39422, 39423)");
        objectStore.clear();
    }

    @Test
    void kbDocAttachmentAccessLimitAndRefCountedCleanup() throws Exception {
        assertTrue(businessAccessRegistry.registeredTypes().contains(KbBusinessTypes.KB_DOC));

        String edAToken = authTokens.token(EDITOR_A, "t394-att-eda");
        String edBToken = authTokens.token(EDITOR_B, "t394-att-edb");
        String readerToken = authTokens.token(READER, "t394-att-reader");

        // 1. 新建草稿文档
        MvcResult draftRes = mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"title\":\"带附件草稿\",\"content\":\"<p>正文</p>\",\"status\":0}"))
                .andExpect(status().isOk())
                .andReturn();
        Object rawDocId = JsonPath.read(draftRes.getResponse().getContentAsString(), "$.data.id");
        long docId = Long.parseLong(rawDocId.toString());

        // 草稿隔离：编辑乙与只读员不能上传、列表或下载
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", edBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(uploadBody(docId, "unauth.pdf", 32)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get("/admin/attachments/businesses/kb.doc/" + docId).header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 2. 上传 20 个附件（第 1 个先测试移除与引用计数）
        long firstAttId = uploadAndComplete(edAToken, docId, "file-1.pdf", 32);
        String firstKey = attachmentMapper.selectById(firstAttId).getObjectKey();
        assertTrue(objectStore.contains(firstKey));

        // 校验发布后 READ 可下载但不能上传/移除
        mockMvc.perform(post("/admin/kb/work/docs/" + docId + "/publish").header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/admin/attachments/businesses/kb.doc/" + docId + "/" + firstAttId + "/download-url")
                        .header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.downloadUrl").isNotEmpty());
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", readerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(uploadBody(docId, "read-deny.pdf", 16)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(delete("/admin/attachments/businesses/kb.doc/" + docId + "/" + firstAttId)
                        .header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 归档空间只读：归档后 EDIT 不能上传，但 READ 仍可下载
        jdbcTemplate.update("UPDATE kb_space SET status = 0 WHERE id = ?", spaceId);
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(uploadBody(docId, "arch-deny.pdf", 16)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/attachments/businesses/kb.doc/" + docId + "/" + firstAttId + "/download-url")
                        .header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        jdbcTemplate.update("UPDATE kb_space SET status = 1 WHERE id = ?", spaceId);

        // 移除第 1 个附件：kb.doc 行置 DELETED；但发布时已复制为 V1 版本自有行（#648，ADR 0110），
        // 同一 object_key 仍被版本行引用，对象保留（跨版本复用文件，历史附件可追溯）。
        mockMvc.perform(delete("/admin/attachments/businesses/kb.doc/" + docId + "/" + firstAttId)
                        .header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(Attachment.DELETED, attachmentMapper.selectById(firstAttId).getStatus());
        assertTrue(objectStore.contains(firstKey), "被历史版本引用的对象不得因当前文档移除而物理删除");

        // 3. 补满 20 个附件，第 21 个被 201 拦截
        long[] ids = new long[20];
        for (int i = 0; i < 20; i++) {
            ids[i] = uploadAndComplete(edAToken, docId, "doc-" + i + ".pdf", 24);
        }
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", edAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(uploadBody(docId, "overflow.pdf", 24)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单文档附件数量不能超过 20 个"));

        // 文档详情接口也返回 20 个文末附件
        mockMvc.perform(get("/admin/kb/work/docs/" + docId).header("token", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.attachments.length()").value(20));

        // 4. 删除文档后，所有 kb.doc 附件软删且 S3 对象在 afterCommit 物理删除；
        //    版本自有行同时置 DELETED，firstKey 的最后一个引用消失，对象此刻才被清理。
        String lastKey = attachmentMapper.selectById(ids[19]).getObjectKey();
        assertTrue(objectStore.contains(lastKey));
        assertTrue(objectStore.contains(firstKey));
        mockMvc.perform(delete("/admin/kb/work/docs/" + docId).header("token", edAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(Attachment.DELETED, attachmentMapper.selectById(ids[19]).getStatus());
        assertFalse(objectStore.contains(lastKey));
        assertFalse(objectStore.contains(firstKey), "删文档后 kb.doc.version 行也置 DELETED，引用归零即删对象");
    }

    private long uploadAndComplete(String token, long docId, String fileName, int sizeBytes) throws Exception {
        MvcResult grantRes = mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(uploadBody(docId, fileName, sizeBytes)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        Object rawId = JsonPath.read(grantRes.getResponse().getContentAsString(), "$.data.attachmentId");
        long attId = Long.parseLong(rawId.toString());
        Attachment pending = attachmentMapper.selectById(attId);
        objectStore.put(pending.getObjectKey(), sizeBytes, "application/pdf");

        mockMvc.perform(post("/admin/attachments/" + attId + "/complete").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return attId;
    }

    private String uploadBody(long docId, String fileName, int sizeBytes) {
        return "{\"businessType\":\"kb.doc\",\"businessId\":" + docId
                + ",\"fileName\":\"" + fileName + "\",\"contentType\":\"application/pdf\",\"sizeBytes\":" + sizeBytes + "}";
    }

    @TestConfiguration
    static class ObjectStoreConfig {

        @Bean
        @Primary
        TestAttachmentObjectStore testKbAttachmentObjectStore() {
            return new TestAttachmentObjectStore();
        }
    }
}
