package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.notice.service.NoticeService;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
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

import java.sql.Timestamp;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 公告发布、已读回执与未读一致性在真实 PostgreSQL 上的 HTTP 合同（#639 T05 / #645）。
 *
 * <p>覆盖：管理侧创建/发布/撤回/重发、读侧 feed/未读弹层/未读角标、重复与并发已读幂等、
 * 撤回后读侧立即隐藏但回执保留；以及管理列表标题筛选保持 MySQL 默认大小写不敏感语义。
 */
@PostgresDbIntegrationTest
class PostgresNoticeDbIntegration {

    private static final long READER = 39610L;
    private static final long READER2 = 39611L;
    private static final long UNREAD = 39612L;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_notice_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private NoticeService noticeService;

    @BeforeEach
    void seedFixtures() {
        cleanFixtures();
        insertUser(READER, "pgnotice_reader", "读者甲");
        insertUser(READER2, "pgnotice_reader2", "读者乙");
        insertUser(UNREAD, "pgnotice_unread", "未读丙");
    }

    @AfterEach
    void cleanFixtures() {
        jdbcTemplate.update("DELETE FROM oa_notice_read WHERE notice_id IN "
                + "(SELECT id FROM oa_notice WHERE title LIKE 'PGNOTICE%')");
        jdbcTemplate.update("DELETE FROM oa_notice_image WHERE notice_id IN "
                + "(SELECT id FROM oa_notice WHERE title LIKE 'PGNOTICE%')");
        jdbcTemplate.update("DELETE FROM oa_notice WHERE title LIKE 'PGNOTICE%'");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id IN (?, ?, ?)", READER, READER2, UNREAD);
        jdbcTemplate.update("DELETE FROM sys_oper_log WHERE oper_name = 'admin' AND title LIKE '通知公告%'");
    }

    @Test
    void publishReadReceiptIdempotencyUnreadConsistencyAndWithdrawOnPostgres() throws Exception {
        String admin = adminToken();
        String reader = token(READER, "pgnotice_reader");
        String reader2 = token(READER2, "pgnotice_reader2");
        String unread = token(UNREAD, "pgnotice_unread");

        MvcResult created = mockMvc.perform(post("/admin/system/notices")
                        .header("token", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"PGNOTICE 已读回执\",\"type\":1,"
                                + "\"content\":\"<p>PGNOTICE正文</p>\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("PGNOTICE 已读回执"))
                .andExpect(jsonPath("$.data.status").value(0))
                .andReturn();
        long noticeId = ((Number) JsonPath.read(
                created.getResponse().getContentAsString(), "$.data.id")).longValue();

        // 草稿：读侧不可见，写回执按不存在拒绝。
        mockMvc.perform(get("/admin/notices/" + noticeId).header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").doesNotExist());
        mockMvc.perform(get("/admin/notices/unread-count").header("token", reader))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").value(0));
        mockMvc.perform(post("/admin/notices/" + noticeId + "/read").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("公告不存在"));

        mockMvc.perform(post("/admin/system/notices/" + noticeId + "/publish").header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.publisherId").value(1))
                .andExpect(jsonPath("$.data.publisherName").value("管理员"));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT publish_time FROM oa_notice WHERE id = ?", Object.class, noticeId));

        // 未读一致性：feed/unread/unread-count/detail 同口径。
        mockMvc.perform(get("/admin/notices/unread-count").header("token", reader))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").value(1));
        mockMvc.perform(get("/admin/notices/unread").header("token", reader))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value((int) noticeId))
                .andExpect(jsonPath("$.data[0].title").value("PGNOTICE 已读回执"));
        mockMvc.perform(get("/admin/notices/feed")
                        .param("page", "1").param("limit", "20").param("unreadOnly", "true")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value((int) noticeId))
                .andExpect(jsonPath("$.data.records[0].read").value(false));
        mockMvc.perform(get("/admin/notices/feed")
                        .param("page", "1").param("limit", "20").param("unreadOnly", "false")
                        .header("token", reader))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].read").value(false));
        mockMvc.perform(get("/admin/notices/" + noticeId).header("token", reader))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("PGNOTICE 已读回执"))
                .andExpect(jsonPath("$.data.content").value("<p>PGNOTICE正文</p>"))
                .andExpect(jsonPath("$.data.read").value(false));

        // 重复已读幂等：只留一行回执，未读归零。
        mockMvc.perform(post("/admin/notices/" + noticeId + "/read").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/notices/" + noticeId + "/read").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, receiptCount(noticeId, READER));
        mockMvc.perform(get("/admin/notices/unread-count").header("token", reader))
                .andExpect(jsonPath("$.data").value(0));
        mockMvc.perform(get("/admin/notices/unread").header("token", reader))
                .andExpect(jsonPath("$.data.length()").value(0));
        mockMvc.perform(get("/admin/notices/feed")
                        .param("page", "1").param("limit", "20").param("unreadOnly", "true")
                        .header("token", reader))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/notices/feed")
                        .param("page", "1").param("limit", "20").param("unreadOnly", "false")
                        .header("token", reader))
                .andExpect(jsonPath("$.data.records[0].read").value(true));
        mockMvc.perform(get("/admin/notices/" + noticeId).header("token", reader))
                .andExpect(jsonPath("$.data.read").value(true));

        // 并发已读：PG 唯一约束 + DuplicateKeyException 翻译后只留一行且不报错。
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(8,
                () -> noticeService.markRead(READER2, noticeId));
        for (Throwable error : errors) {
            assertNull(error, () -> "并发已读不得失败: " + error);
        }
        assertEquals(1, receiptCount(noticeId, READER2), "并发已读只能落一行回执");
        mockMvc.perform(get("/admin/notices/unread-count").header("token", reader2))
                .andExpect(jsonPath("$.data").value(0));

        // 撤回：读侧立即隐藏且未读数归零，回执保留；撤回公告不能写已读。
        mockMvc.perform(post("/admin/system/notices/" + noticeId + "/withdraw").header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(2));
        mockMvc.perform(get("/admin/notices/feed")
                        .param("page", "1").param("limit", "20").param("unreadOnly", "false")
                        .header("token", unread))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/notices/" + noticeId).header("token", reader))
                .andExpect(jsonPath("$.data").doesNotExist());
        mockMvc.perform(get("/admin/notices/unread-count").header("token", unread))
                .andExpect(jsonPath("$.data").value(0));
        mockMvc.perform(post("/admin/notices/" + noticeId + "/read").header("token", unread))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("公告不存在"));
        assertEquals(1, receiptCount(noticeId, READER), "撤回不得删除既有回执");
        assertEquals(1, receiptCount(noticeId, READER2));

        // 重新发布：刷新 publish_time，既有回执仍有效，未读用户重新计入未读。
        mockMvc.perform(post("/admin/system/notices/" + noticeId + "/publish").header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        mockMvc.perform(get("/admin/notices/" + noticeId).header("token", reader))
                .andExpect(jsonPath("$.data.read").value(true));
        mockMvc.perform(get("/admin/notices/unread-count").header("token", reader))
                .andExpect(jsonPath("$.data").value(0));
        mockMvc.perform(get("/admin/notices/unread-count").header("token", unread))
                .andExpect(jsonPath("$.data").value(1));
        assertEquals(1, receiptCount(noticeId, READER2));
    }

    @Test
    void adminTitleFilterMatchesCaseInsensitivelyOnPostgresLikeMysqlCollation() throws Exception {
        String admin = adminToken();
        mockMvc.perform(post("/admin/system/notices")
                        .header("token", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"PGNOTICE Alpha 公告\",\"type\":1,\"content\":\"<p>甲</p>\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/system/notices")
                        .header("token", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"PGNOTICE Beta 公告\",\"type\":2,\"content\":\"<p>乙</p>\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // MySQL 默认 utf8mb4 排序规则大小写不敏感；PG 的 LIKE 大小写敏感，必须以 LOWER 两侧对齐语义。
        mockMvc.perform(get("/admin/system/notices")
                        .param("title", "pgnotice alpha")
                        .header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].title").value("PGNOTICE Alpha 公告"));

        mockMvc.perform(get("/admin/system/notices")
                        .param("title", "PGNOTICE")
                        .header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2));
    }

    @Test
    void adminListOrdersNullCreateTimesLastOnPostgres() throws Exception {
        String admin = adminToken();
        long timedId = createNotice(admin, "PGNOTICE 空时间有");
        long nullId = createNotice(admin, "PGNOTICE 空时间无");
        jdbcTemplate.update("UPDATE oa_notice SET create_time = ? WHERE id = ?",
                Timestamp.valueOf("2026-06-02 10:00:00"), timedId);
        jdbcTemplate.update("UPDATE oa_notice SET create_time = NULL WHERE id = ?", nullId);

        mockMvc.perform(get("/admin/system/notices")
                        .param("title", "PGNOTICE 空时间")
                        .param("page", "1").param("limit", "10")
                        .header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].id").value((int) timedId))
                .andExpect(jsonPath("$.data.records[1].id").value((int) nullId));
        mockMvc.perform(get("/admin/system/notices")
                        .param("title", "PGNOTICE 空时间")
                        .param("page", "1").param("limit", "1")
                        .header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value((int) timedId));
    }

    private long createNotice(String token, String title) throws Exception {
        MvcResult created = mockMvc.perform(post("/admin/system/notices")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\",\"type\":1,"
                                + "\"content\":\"<p>空时间口径</p>\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return ((Number) JsonPath.read(
                created.getResponse().getContentAsString(), "$.data.id")).longValue();
    }

    private int receiptCount(long noticeId, long userId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_notice_read WHERE notice_id = ? AND user_id = ?",
                Integer.class, noticeId, userId);
    }

    private void insertUser(long id, String username, String name) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, ?, '', ?, 1, 0)", id, username, name);
    }

    private String adminToken() {
        return PostgresTestFixtures.adminToken(authTokens);
    }

    private String token(long userId, String username) {
        return PostgresTestFixtures.token(authTokens, userId, username);
    }
}
