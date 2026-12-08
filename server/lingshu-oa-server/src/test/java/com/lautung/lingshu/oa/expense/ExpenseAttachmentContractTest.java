package com.lautung.lingshu.oa.expense;

import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.process.attachment.AttachmentMapper;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.process.attachment.BusinessAttachmentAccessRegistry;
import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import com.lautung.lingshu.oa.process.mapper.OaProcessMapper;
import com.lautung.lingshu.oa.support.InMemoryRedisTemplate;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #383 的附件业务键合同：{@code oa_attachment} 业务键分支的上传鉴权、完成即 {@code ATTACHED}
 * 且免 TTL 清理、下载鉴权、移除后按引用计数物理删对象，以及审批快照复制生成独立
 * {@code storage_id}/{@code object_key}。
 *
 * <p>切片 schema 只建三张报销表（业务表）；{@code oa_attachment} 的业务键列由真迁移 V145
 * 在主上下文里加好。权限判定全走 {@link BusinessAttachmentAccessRegistry} 收集的真实端口。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/expense-contract-schema.sql"})
class ExpenseAttachmentContractTest {

    private static final String INVOICE_TYPE = ExpenseBusinessTypes.INVOICE_ATTACHMENT;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AttachmentMapper attachmentMapper;

    @Autowired
    private AttachmentService attachmentService;

    @Autowired
    private OaProcessMapper processMapper;

    @Autowired
    private BusinessAttachmentAccessRegistry businessAccessRegistry;

    @Autowired
    private TestAttachmentObjectStore objectStore;

    @BeforeEach
    void resetAttachments() {
        objectStore.clear();
        jdbcTemplate.update("DELETE FROM oa_attachment");
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM oa_attachment");
    }

    @Test
    void registryExposesTheInvoiceAccessPort() {
        assertTrue(businessAccessRegistry.registeredTypes().contains(INVOICE_TYPE));
    }

    @Test
    void businessUploadRequiresEditRightAndCompletesStraightToAttached() throws Exception {
        String aliceToken = loginToken("alice");
        String lisiToken = loginToken("lisi");

        // 非本人（lisi 不是该发票所属单据申请人）：205 拒绝。
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", lisiToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(uploadBody("6001", "invoice.pdf", 42)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        long attachmentId = uploadAndRegister(aliceToken, "6001", "invoice.pdf", 42);
        Attachment attached = attachmentMapper.selectById(attachmentId);
        assertEquals(Attachment.ATTACHED, attached.getStatus());
        assertEquals(INVOICE_TYPE, attached.getBusinessType());
        assertEquals(6001L, attached.getBusinessId());
        assertTrue(attached.getObjectKey().startsWith("attachments/"));
        assertFalse(objectStore.contains("pending/" + attached.getStorageId()));

        // 完成即 ATTACHED：pending 清理不碰它，对象仍在。
        attachmentService.cleanupExpiredPending();
        assertEquals(Attachment.ATTACHED, attachmentMapper.selectById(attachmentId).getStatus());
        assertTrue(objectStore.contains(attached.getObjectKey()));

        // 审批中单据（lisi 名下，invoice 6002）冻结：本人也不能增删。
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", lisiToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(uploadBody("6002", "frozen.pdf", 10)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 上传与业务键互斥：同时给 processId 被拒。
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessType\":\"expense.invoice\",\"businessId\":6001,"
                                + "\"processId\":9,\"fileName\":\"x.pdf\",\"sizeBytes\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("业务附件不能同时绑定审批或草稿"));
    }

    @Test
    void listingAndDownloadRequireInvoiceReadRight() throws Exception {
        String aliceToken = loginToken("alice");
        String lisiToken = loginToken("lisi");
        long attachmentId = uploadAndRegister(aliceToken, "6001", "invoice.pdf", 42);

        // 本人可见并可下载。
        mockMvc.perform(get("/admin/attachments/businesses/" + INVOICE_TYPE + "/6001")
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].fileName").value("invoice.pdf"));

        mockMvc.perform(post("/admin/attachments/businesses/" + INVOICE_TYPE + "/6001/"
                        + attachmentId + "/download-url").header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.downloadUrl").isNotEmpty());

        // 非本人且不在数据范围：205（列表与下载都拒绝）。
        mockMvc.perform(get("/admin/attachments/businesses/" + INVOICE_TYPE + "/6001")
                        .header("token", lisiToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        mockMvc.perform(post("/admin/attachments/businesses/" + INVOICE_TYPE + "/6001/"
                        + attachmentId + "/download-url").header("token", lisiToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 越权用别的 businessId 也拿不到该附件。
        mockMvc.perform(post("/admin/attachments/businesses/" + INVOICE_TYPE + "/6002/"
                        + attachmentId + "/download-url").header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    @Test
    void removingAnInvoiceAttachmentDeletesTheObjectOnlyWhenUnreferenced() throws Exception {
        String aliceToken = loginToken("alice");
        long attachmentId = uploadAndRegister(aliceToken, "6001", "invoice.pdf", 42);
        String objectKey = attachmentMapper.selectById(attachmentId).getObjectKey();
        assertTrue(objectStore.contains(objectKey));

        mockMvc.perform(delete("/admin/attachments/businesses/" + INVOICE_TYPE + "/6001/"
                        + attachmentId).header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertEquals(Attachment.DELETED, attachmentMapper.selectById(attachmentId).getStatus());
        assertFalse(objectStore.contains(objectKey));

        // 再次移除同一行：已删不再重复处理。
        mockMvc.perform(delete("/admin/attachments/businesses/" + INVOICE_TYPE + "/6001/"
                        + attachmentId).header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    @Test
    void snapshotCopyCreatesAnIndependentProcessOwnedObject() throws Exception {
        String aliceToken = loginToken("alice");
        long attachmentId = uploadAndRegister(aliceToken, "6001", "invoice.pdf", 42);
        Attachment business = attachmentMapper.selectById(attachmentId);

        // 走 ApprovalWriter.startBusiness 的真实快照路径不可行（需要已发布业务模板），
        // 这里直接调端口底层方法验证「复制成独立行 + 独立对象」的契约。
        attachmentService.copyBusinessAttachmentsToProcess(
                INVOICE_TYPE, 6001L, 777L, 2L, List.of(attachmentId));

        Attachment snapshot = attachmentMapper.selectList(null).stream()
                .filter(row -> Long.valueOf(777L).equals(row.getProcessId()))
                .findFirst()
                .orElseThrow();
        assertNotEquals(business.getStorageId(), snapshot.getStorageId());
        assertNotEquals(business.getObjectKey(), snapshot.getObjectKey());
        assertTrue(snapshot.getObjectKey().startsWith("attachments/"));
        assertEquals(Attachment.ATTACHED, snapshot.getStatus());
        assertEquals(null, snapshot.getBusinessType());
        assertEquals(null, snapshot.getBusinessId());
        assertTrue(objectStore.contains(snapshot.getObjectKey()));

        // 业务侧原行不动。
        Attachment reloaded = attachmentMapper.selectById(attachmentId);
        assertEquals(business.getObjectKey(), reloaded.getObjectKey());
        assertEquals(INVOICE_TYPE, reloaded.getBusinessType());
    }

    @Test
    void snapshotCopyRejectsAttachmentIdsOutsideTheBusinessRow() throws Exception {
        String aliceToken = loginToken("alice");
        long attachmentId = uploadAndRegister(aliceToken, "6001", "invoice.pdf", 42);

        org.junit.jupiter.api.Assertions.assertThrows(
                com.lautung.lingshu.oa.framework.config.exception.BusinessException.class,
                () -> attachmentService.copyBusinessAttachmentsToProcess(
                        INVOICE_TYPE, 6002L, 778L, 2L, List.of(attachmentId)));
        assertEquals(0L, processMapper.selectCount(null));
    }

    private long uploadAndRegister(String token, String businessId, String fileName, long size)
            throws Exception {
        String response = mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(uploadBody(businessId, fileName, size)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        long attachmentId = ((Number) JsonPath.read(response, "$.data.attachmentId")).longValue();
        Attachment attachment = attachmentMapper.selectById(attachmentId);
        objectStore.put(attachment.getObjectKey(), size, "application/pdf");

        mockMvc.perform(post("/admin/attachments/" + attachmentId + "/complete")
                        .header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.fileName").value(fileName));
        return attachmentId;
    }

    private static String uploadBody(String businessId, String fileName, long size) {
        return "{\"businessType\":\"" + INVOICE_TYPE + "\",\"businessId\":" + businessId
                + ",\"fileName\":\"" + fileName + "\",\"contentType\":\"application/pdf\","
                + "\"sizeBytes\":" + size + "}";
    }

    private String loginToken(String username) throws Exception {
        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(loginBody, "$.data.token");
    }

    @TestConfiguration
    static class AttachmentObjectStoreTestConfiguration {
        @Bean
        @Primary
        TestAttachmentObjectStore testAttachmentObjectStore() {
            return new TestAttachmentObjectStore();
        }

        @Bean
        @Primary
        RedisTemplate<String, String> redisTemplate() {
            return new InMemoryRedisTemplate();
        }
    }
}
