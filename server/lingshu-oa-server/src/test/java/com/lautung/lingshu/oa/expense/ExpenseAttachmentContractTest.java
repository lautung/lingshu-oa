package com.lautung.lingshu.oa.expense;

import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.process.attachment.AttachmentMapper;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.process.attachment.BusinessAttachmentAccessRegistry;
import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import com.lautung.lingshu.oa.process.mapper.OaProcessMapper;
import com.lautung.lingshu.oa.support.ContractFixtures;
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
        // 下载用例断言「范围内 + 有页面授予」才放行，任何残留角色都可能把 205 变成 200
        // （data_scope 为 null 的角色会被解析成档位 5，凭空给出一行本人可见）。
        ContractFixtures.clearApprovalAccountRoles(jdbcTemplate);
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM oa_attachment");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 9220 AND 9229");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id BETWEEN 9220 AND 9229");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id BETWEEN 9220 AND 9229");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 9220 AND 9229");
        jdbcTemplate.update("DELETE FROM expense_claim_item");
        jdbcTemplate.update("DELETE FROM expense_invoice");
        jdbcTemplate.update("DELETE FROM expense_claim WHERE id BETWEEN 7000 AND 7099");
        // 部门树夹具按区间回收：sys_dept 全库共享，留下的行会污染别的类对下拉内容的断言。
        jdbcTemplate.update("DELETE FROM sys_dept WHERE id BETWEEN 9500 AND 9699");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = NULL WHERE username IN ('zhangsan', 'lisi')");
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

    /**
     * 后台发票下载的五条判定（{@code ExpenseInvoiceAttachmentPort#canDownload}）：
     * 发票行 → 单据 → 本人短路 → 非草稿 → 范围 ∧ 页面授予。五条各钉一次，反例要能指认
     * 是哪一档挡下的——下载路径没有 {@code @BackofficeCheck}，页面授予必须由端口自己判。
     *
     * <p>夹具：发票 7001 挂在 lisi 名下「已通过」单据 7001（部门 9500），发票 7002 挂在
     * lisi 名下草稿单据 7002。zhangsan 做后台读的人（说明书里非本人）。页面授予按
     * {@code sys_menu.path} 造、按钮点按 {@code perms} 造，菜单行由真迁移 V145 种好。
     */
    @Test
    void invoiceDownloadRequiresPageGrantAndDataScopeForNonOwners() throws Exception {
        // 档位 2 的自定部门必须真的在 sys_dept 里：DataScopeResolver 只把「当前树里还有」
        // 的 sys_role_dept 行并进可见集，指向不存在的部门等于零行。
        insertDept(9500, 0, ",0,9500,");
        jdbcTemplate.update("INSERT INTO expense_claim (id, applicant_id, dept_id, reason, "
                + "total_amount, status, pay_status, submit_time, finish_time, is_deleted) "
                + "VALUES (7001, 4, 9500, '财务单', 500.00, 2, 0, CURRENT_TIMESTAMP, "
                + "CURRENT_TIMESTAMP, 0)");
        jdbcTemplate.update("INSERT INTO expense_claim (id, applicant_id, dept_id, reason, "
                + "total_amount, status, pay_status, is_deleted) "
                + "VALUES (7002, 4, 9500, '草稿单', 100.00, 0, 0, 0)");
        jdbcTemplate.update("INSERT INTO expense_invoice (id, claim_id, invoice_no, amount, is_deleted) "
                + "VALUES (7001, 7001, 'INV-GRANTED', 500.00, 0)");
        jdbcTemplate.update("INSERT INTO expense_invoice (id, claim_id, invoice_no, amount, is_deleted) "
                + "VALUES (7002, 7002, 'INV-DRAFT', 100.00, 0)");
        long decidedAttachment = registerAttachedRow(7001, "decided.pdf");
        long draftAttachment = registerAttachedRow(7002, "draft.pdf");

        String lisiToken = loginToken("lisi");
        String outsiderToken = loginToken("zhangsan");
        // 可见性只由档位 2 的 sys_role_dept 决定：zhangsan 的 9600 到第 5/6 条才落库，
        // 前四条是悬空引用也无妨——档位 2 不读「本部门」，只看授予的部门集。
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 9500 WHERE username = 'lisi'");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 9600 WHERE username = 'zhangsan'");

        // 1) 本人：不受页面授予约束，列表与 download-url 都 200。
        mockMvc.perform(get("/admin/attachments/businesses/" + INVOICE_TYPE + "/7001")
                        .header("token", lisiToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1));
        mockMvc.perform(post("/admin/attachments/businesses/" + INVOICE_TYPE + "/7001/"
                        + decidedAttachment + "/download-url").header("token", lisiToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.downloadUrl").isNotEmpty());

        // 2) 他人 + 在范围内 + 持统计页（任一页面即可，不必是台账页）：两端都 200。
        grantRole(9220L, 3L, 2, List.of(9500L), "statPage");
        mockMvc.perform(get("/admin/attachments/businesses/" + INVOICE_TYPE + "/7001")
                        .header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1));
        mockMvc.perform(post("/admin/attachments/businesses/" + INVOICE_TYPE + "/7001/"
                        + decidedAttachment + "/download-url").header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 3) 他人草稿 + 在范围内 + 持页面授予：草稿永不外露 → 205。
        mockMvc.perform(get("/admin/attachments/businesses/" + INVOICE_TYPE + "/7002")
                        .header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/attachments/businesses/" + INVOICE_TYPE + "/7002/"
                        + draftAttachment + "/download-url").header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 4) 他人 + 在范围内但只有付款按钮点（无报销页面授予）→ 205。
        //    BackofficeGrant 只把「父页面也被授予」的按钮计入 permissions，所以这里的按钮点
        //    实际不生效；这条真正钉住的是「没有任何报销页面授予就不能下」。
        //    第 5 条（授了无关页面）才是把「页面授予」与「有任何后台授予」区分开的那条。
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = 9220");
        grantRole(9221L, 3L, 2, List.of(9500L), "payButton");
        mockMvc.perform(get("/admin/attachments/businesses/" + INVOICE_TYPE + "/7001")
                        .header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/attachments/businesses/" + INVOICE_TYPE + "/7001/"
                        + decidedAttachment + "/download-url").header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 5) 他人 + 在范围内但持的是**无关页面**（/system/sysUser）：205。
        //    这条防的是「只要有任意后台页面就放行」（hasAnyPage 形状）：报销页面白名单里
        //    一个都没授，判定必须拒绝，否则任何后台角色都能读别人的发票文件。
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = 9221");
        grantRole(9223L, 3L, 2, List.of(9500L), "sysUserPage");
        mockMvc.perform(get("/admin/attachments/businesses/" + INVOICE_TYPE + "/7001")
                        .header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/attachments/businesses/" + INVOICE_TYPE + "/7001/"
                        + decidedAttachment + "/download-url").header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 6) 他人 + 持报销页面授予但范围外（部门集只给 9601，不含 9500）：205。
        //    与第 2 条「两个条件都有 → 200」合起来，证明下载权是「范围 ∧ 报销页面授予」的
        //    合取——只测一条反例时，把判定放宽成「任一条件成立」也能骗过。
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = 9223");
        insertDept(9600, 0, ",0,9600,");
        insertDept(9601, 0, ",0,9601,");
        grantRole(9222L, 3L, 2, List.of(9601L), "ledgerPage");
        mockMvc.perform(get("/admin/attachments/businesses/" + INVOICE_TYPE + "/7001")
                        .header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/attachments/businesses/" + INVOICE_TYPE + "/7001/"
                        + decidedAttachment + "/download-url").header("token", outsiderToken))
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

    /**
     * 直接插一条已确认的业务附件行（不经上传接口）：下载用例只关心读判定，
     * 上传路径已由 {@code businessUploadRequiresEditRightAndCompletesStraightToAttached} 钉住。
     */
    private long registerAttachedRow(long invoiceId, String fileName) {
        Attachment attachment = new Attachment();
        attachment.setOwnerUserId(4L);
        attachment.setBusinessType(INVOICE_TYPE);
        attachment.setBusinessId(invoiceId);
        attachment.setStorageId(java.util.UUID.randomUUID().toString());
        attachment.setObjectKey("attachments/" + java.util.UUID.randomUUID());
        attachment.setFileName(fileName);
        attachment.setContentType("application/pdf");
        attachment.setSizeBytes(42L);
        attachment.setStatus(Attachment.ATTACHED);
        attachmentMapper.insert(attachment);
        objectStore.put(attachment.getObjectKey(), 42L, "application/pdf");
        return attachment.getId();
    }

    /** 授角色 + 挂到用户：页面/按钮按 {@code sys_menu} 反查，自定部门（档位 2）写 {@code sys_role_dept}。 */
    private void grantRole(long roleId, long userId, int dataScope, List<Long> customDepts,
                           String... keys) {
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, ?, ?, ?, 0)", roleId, "expense-att-" + roleId, "expense_att_" + roleId,
                dataScope);
        for (Long deptId : customDepts) {
            jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id, is_deleted) VALUES (?, ?, 0)",
                    roleId, deptId);
        }
        for (String key : keys) {
            String where = switch (key) {
                case "ledgerPage" -> "path = '/business/expense/ledger' AND type = 1";
                case "statPage" -> "path = '/business/expense/stat' AND type = 1";
                // 无关页面：证明「有任意后台页面」不等于「有报销页面授予」。
                case "sysUserPage" -> "path = '/system/sysUser' AND type = 1";
                case "payButton" -> "perms = 'expense:claim:pay' AND type = 2";
                default -> throw new IllegalArgumentException(key);
            };
            Long menuId = jdbcTemplate.queryForObject(
                    "SELECT id FROM sys_menu WHERE " + where + " AND is_deleted = 0", Long.class);
            jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                    roleId, menuId);
        }
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, ?, 0)",
                roleId, userId);
    }

    private void insertDept(long id, long parentId, String ancestors) {
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, "
                + "status, is_deleted) VALUES (?, ?, ?, ?, 0, 1, 0)", id, parentId, ancestors,
                "发票部门" + id);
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
