package com.lautung.lingshu.oa.notice;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.notice.image.NoticeImageStore;
import com.lautung.lingshu.oa.notice.service.NoticeImageService;
import com.lautung.lingshu.oa.notice.service.NoticeService;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.QueryCountTestConfig;
import com.lautung.lingshu.oa.support.QueryCountTestConfig.QueryCounter;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.notice.NoticeRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 公告图片合同（ADR 0055，#218）：真实 Flyway + H2，对象存储用内存假实现替换
 * {@code S3NoticeImageStore}，不需要 MinIO。
 *
 * <p>钉住：5MB 上限与容器 multipart 配置的边界、Content-Type + 魔数（含 SVG 拒绝）、
 * 上传按钮点（add 或 edit，页面授予仍必需）、读权限（上传人始终可读自己的图片，
 * 其他人只读已绑定已发布公告）、保存时绑定/解绑重算、删公告清对象、孤儿清理。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_notice_image_contract;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({LoginAuthContractTest.InMemoryRedisConfig.class, NoticeImageContractTest.ImageStoreConfig.class,
        QueryCountTestConfig.class})
class NoticeImageContractTest {

    private static final long UPLOADER_ID = 401L;
    private static final String UPLOADER = "notice-img-uploader";
    private static final long OTHER_ID = 402L;
    private static final String OTHER = "notice-image-other";
    private static final long EDITOR_ID = 403L;
    private static final String EDITOR = "notice-image-editor";
    private static final long PAGE_ONLY_ID = 404L;
    private static final String PAGE_ONLY = "notice-img-pageonly";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private NoticeImageService imageService;

    @Autowired
    private NoticeService noticeService;

    @Autowired
    private TestNoticeImageStore imageStore;

    @Autowired
    private QueryCounter queryCounter;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Value("${spring.servlet.multipart.max-file-size}")
    private DataSize multipartMaxFileSize;

    @BeforeEach
    void seedFixtures() {
        cleanFixtures();
        imageStore.clear();
        insertUser(UPLOADER_ID, UPLOADER);
        insertUser(OTHER_ID, OTHER);
        insertUser(EDITOR_ID, EDITOR);
        insertUser(PAGE_ONLY_ID, PAGE_ONLY);

        Integer pageId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = '/system/notice' AND type = 1", Integer.class);
        Integer addId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE perms = 'system:notice:add' AND type = 2", Integer.class);
        Integer editId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE perms = 'system:notice:edit' AND type = 2", Integer.class);
        // 801 add-only / 802 edit-only / 803 仅页面授予（两个按钮都没有）。
        grantRole(801, "notice_image_add", UPLOADER_ID, pageId, addId);
        grantRole(802, "notice_image_edit", EDITOR_ID, pageId, editId);
        grantRole(803, "notice_image_page", PAGE_ONLY_ID, pageId);
    }

    private void grantRole(int roleId, String roleCode, long userId, Integer... menuIds) {
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, is_deleted) "
                + "VALUES (?, ?, ?, 0)", roleId, roleCode, roleCode);
        for (Integer menuId : menuIds) {
            jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                    roleId, menuId);
        }
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id, is_deleted) VALUES (?, ?, 0)",
                userId, roleId);
    }

    @AfterEach
    void removeFixtures() {
        cleanFixtures();
        imageStore.clear();
    }

    @Test
    void uploadsValidImageAndReturnsSameOriginUrl() throws Exception {
        byte[] content = pngBytes(32);
        long imageId = upload(adminToken(), "a.png", "image/png", content);

        mockMvc.perform(multipart("/admin/system/notices/images")
                        .file(new MockMultipartFile("file", "b.png", "image/png", content))
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.url", matchesPattern("^/admin/notices/images/\\d+$")));

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM oa_notice_image WHERE id = ?", imageId);
        assertNull(row.get("notice_id"));
        assertEquals(1L, ((Number) row.get("uploader_id")).longValue());
        assertTrue(((String) row.get("object_key")).startsWith("notices/"),
                String.valueOf(row.get("object_key")));
        assertEquals("image/png", row.get("content_type"));
        assertEquals((long) content.length, ((Number) row.get("size")).longValue());
        assertArrayEquals(content, imageStore.get((String) row.get("object_key")));
    }

    @Test
    void rejectsSvgMagicMismatchUnsupportedTypeAndOversize() throws Exception {
        int rowsBefore = imageRowCount();

        // SVG：声明类型不在白名单。
        expectUploadCode("image/svg+xml", "<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".getBytes(),
                201, "图片类型不支持");
        // SVG：声明成 png，魔数识别不出来。
        expectUploadCode("image/png", "<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".getBytes(),
                201, "图片类型不支持");
        // 声明 png、内容却是 jpeg：Content-Type 与魔数不一致。
        expectUploadCode("image/png", jpegBytes(), 201, "图片内容与类型不一致");
        // 5MB + 1 字节：超过公告图片上限（容器已放到 6MB，到达业务规则）。
        expectUploadCode("image/png", pngBytes((int) DataSize.ofMegabytes(5).toBytes() + 1),
                201, "图片超过 5 MB 限制");
        // 非图片类型。
        expectUploadCode("text/plain", "hello".getBytes(), 201, "图片类型不支持");

        assertEquals(rowsBefore, imageRowCount(), "被拒绝的上传不得留下元数据行");
        assertTrue(imageStore.keys().isEmpty(), "被拒绝的上传不得写对象");
    }

    @Test
    void multipartLimitConfigAllowsImagesBetweenOneAndFiveMegabytes() throws Exception {
        // 容器默认 1MB 会把 5MB 图片挡在 service 之前；配置必须高于业务上限（ADR 0055/#218）。
        assertTrue(multipartMaxFileSize.toBytes() > DataSize.ofMegabytes(5).toBytes(),
                "spring.servlet.multipart.max-file-size 必须大于公告图片的 5MB 业务上限");

        byte[] twoMegabytes = pngBytes((int) DataSize.ofMegabytes(2).toBytes());
        long imageId = upload(adminToken(), "big.png", "image/png", twoMegabytes);
        assertEquals(twoMegabytes.length, ((Number) jdbcTemplate.queryForObject(
                "SELECT size FROM oa_notice_image WHERE id = ?", Long.class, imageId)).intValue());
    }

    @Test
    void uploadAcceptsAddOrEditButtonButStillRequiresThePageGrant() throws Exception {
        // add-only：可以上传。
        expectUploadCode(token(UPLOADER_ID, UPLOADER), 200);
        // edit-only：编辑者用同一个编辑器，也可以上传。
        expectUploadCode(token(EDITOR_ID, EDITOR), 200);
        // 有页面授予但两个按钮都没有：205，且不留元数据行。
        expectUploadCode(token(PAGE_ONLY_ID, PAGE_ONLY), 205, "没有操作权限");
        assertEquals(2, imageRowCount(), "被拒绝的上传不得留下元数据行");
    }

    @Test
    void imageReadRequiresPublishedBindingOrOwnership() throws Exception {
        byte[] content = pngBytes(16);
        String uploaderToken = token(UPLOADER_ID, UPLOADER);
        long imageId = upload(uploaderToken, "a.png", "image/png", content);
        String url = "/admin/notices/images/" + imageId;

        // 未绑定：上传人可读，其他登录用户 205，匿名 401。
        mockMvc.perform(get(url).header("token", uploaderToken))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(result -> assertArrayEquals(content, result.getResponse().getContentAsByteArray()));

        mockMvc.perform(get(url).header("token", token(OTHER_ID, OTHER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(get(url))
                .andExpect(status().isUnauthorized());

        // 绑定到上传人的草稿：上传人仍可读（编辑器预览），其他人不可读。
        long noticeId = createNoticeWithImages(uploaderToken, "绑图公告", url);
        mockMvc.perform(get(url).header("token", uploaderToken))
                .andExpect(status().isOk())
                .andExpect(result -> assertArrayEquals(content, result.getResponse().getContentAsByteArray()));
        mockMvc.perform(get(url).header("token", token(OTHER_ID, OTHER)))
                .andExpect(jsonPath("$.code").value(205));

        // 发布后，任何登录用户可读。
        mockMvc.perform(post("/admin/system/notices/" + noticeId + "/publish").header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get(url).header("token", token(OTHER_ID, OTHER)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(result -> assertArrayEquals(content, result.getResponse().getContentAsByteArray()));

        // 撤回：其他登录用户读不到，上传人仍可读。
        mockMvc.perform(post("/admin/system/notices/" + noticeId + "/withdraw").header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get(url).header("token", token(OTHER_ID, OTHER)))
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get(url).header("token", uploaderToken))
                .andExpect(status().isOk())
                .andExpect(result -> assertArrayEquals(content, result.getResponse().getContentAsByteArray()));

        // 删除：图片行与对象一起消失，按不存在处理。
        mockMvc.perform(post("/admin/system/notices/" + noticeId + "/publish").header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(200));
        String objectKey = jdbcTemplate.queryForObject(
                "SELECT object_key FROM oa_notice_image WHERE id = ?", String.class, imageId);
        mockMvc.perform(delete("/admin/system/notices/" + noticeId).header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(200));

        assertEquals(0, imageRowCount());
        assertFalse(imageStore.keys().contains(objectKey), "删除公告必须删除绑定的图片对象");
        mockMvc.perform(get(url).header("token", uploaderToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("图片不存在"));
    }

    @Test
    void saveAndUpdateRebindImagesByContent() throws Exception {
        long first = upload(adminToken(), "a.png", "image/png", pngBytes(8));
        long second = upload(adminToken(), "b.png", "image/png", pngBytes(9));
        String firstUrl = "/admin/notices/images/" + first;
        String secondUrl = "/admin/notices/images/" + second;

        long noticeId = createNoticeWithImages(adminToken(), "绑定重算", firstUrl);
        assertEquals(noticeId, boundNoticeId(first));
        assertNull(boundNoticeId(second));

        // 换成第二张：第一张解除绑定、第二张绑定。
        mockMvc.perform(put("/admin/system/notices/" + noticeId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(noticeJson("绑定重算", 1, "<p><img src=\"" + secondUrl + "\"></p>")))
                .andExpect(jsonPath("$.code").value(200));
        assertNull(boundNoticeId(first));
        assertEquals(noticeId, boundNoticeId(second));

        // 正文清空：两张都解除绑定。
        mockMvc.perform(put("/admin/system/notices/" + noticeId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(noticeJson("绑定重算", 1, "<p>无图</p>")))
                .andExpect(jsonPath("$.code").value(200));
        assertNull(boundNoticeId(first));
        assertNull(boundNoticeId(second));
    }

    @Test
    void createAndUpdateStripInvalidImageIdsWhileBindingValidImagesAndRejectingMissingPositiveIds()
            throws Exception {
        long first = upload(adminToken(), "a.png", "image/png", pngBytes(8));
        long second = upload(adminToken(), "b.png", "image/png", pngBytes(9));
        String firstUrl = "/admin/notices/images/" + first;
        String secondUrl = "/admin/notices/images/" + second;

        String createContent = "<p>新建正文</p>"
                + "<img src=\"" + firstUrl + "\">"
                + "<img src=\"/admin/notices/images/0\">"
                + "<img src=\"/admin/notices/images/01\">"
                + "<img src=\"/admin/notices/images/9223372036854775808\">"
                + "<img src=\"/admin/notices/images/9999999999999999999999\">";

        MvcResult created = mockMvc.perform(post("/admin/system/notices")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(noticeJson("非法图剥离", 1, createContent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.content").value("<p>新建正文</p><img src=\"" + firstUrl + "\">"))
                .andReturn();
        long noticeId = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.data.id"))
                .longValue();

        assertEquals("<p>新建正文</p><img src=\"" + firstUrl + "\">", storedContent(noticeId));
        assertEquals(noticeId, boundNoticeId(first));
        assertNull(boundNoticeId(second));

        String updateContent = "<p>编辑正文</p>"
                + "<img src=\"" + secondUrl + "\">"
                + "<img src=\"/admin/notices/images/0\">"
                + "<img src=\"/admin/notices/images/00\">"
                + "<img src=\"/admin/notices/images/000000000000000000001\">"
                + "<img src=\"/admin/notices/images/9999999999999999999999\">";

        mockMvc.perform(put("/admin/system/notices/" + noticeId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(noticeJson("非法图剥离", 1, updateContent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.content").value("<p>编辑正文</p><img src=\"" + secondUrl + "\">"));

        assertEquals("<p>编辑正文</p><img src=\"" + secondUrl + "\">", storedContent(noticeId));
        assertNull(boundNoticeId(first));
        assertEquals(noticeId, boundNoticeId(second));

        // 格式合法但库里不存在的正 Long 图片 ID 仍维持既有业务拒绝。
        mockMvc.perform(post("/admin/system/notices")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(noticeJson("不存在的正数图", 1, "<p><img src=\"/admin/notices/images/999999\"></p>")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("公告图片不存在"));

        mockMvc.perform(put("/admin/system/notices/" + noticeId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(noticeJson("非法图剥离", 1, "<p><img src=\"/admin/notices/images/999999\"></p>")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("公告图片不存在"));
    }

    @Test
    void cannotBindAnotherUsersImageOrAnImageBoundElsewhere() throws Exception {
        // 上传者是 401（页面 + add），管理员不能把别人的图绑走。
        long foreign = upload(token(UPLOADER_ID, UPLOADER), "foreign.png", "image/png", pngBytes(8));
        String foreignUrl = "/admin/notices/images/" + foreign;

        mockMvc.perform(post("/admin/system/notices")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(noticeJson("借图", 1, "<p><img src=\"" + foreignUrl + "\"></p>")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("公告图片不存在"));

        // 401 自己可以绑定；再被别的公告引用时按「已被使用」拒绝。
        long ownNotice = createNoticeWithImages(token(UPLOADER_ID, UPLOADER), "自己的图", foreignUrl);
        assertEquals(ownNotice, boundNoticeId(foreign));

        mockMvc.perform(post("/admin/system/notices")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(noticeJson("重复使用", 1, "<p><img src=\"" + foreignUrl + "\"></p>")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("公告图片已被使用"));
    }

    @Test
    void orphanCleanupDeletesOnlyExpiredUnboundImages() throws Exception {
        long bound = upload(adminToken(), "bound.png", "image/png", pngBytes(8));
        long orphan = upload(adminToken(), "orphan.png", "image/png", pngBytes(9));
        String boundUrl = "/admin/notices/images/" + bound;
        long noticeId = createNoticeWithImages(adminToken(), "清理样本", boundUrl);

        String boundKey = objectKeyOf(bound);
        String orphanKey = objectKeyOf(orphan);
        // 两张都超过 24 小时：绑定的保留、未绑定的清理。
        jdbcTemplate.update("UPDATE oa_notice_image SET update_time = DATEADD('HOUR', -25, CURRENT_TIMESTAMP) "
                + "WHERE id IN (?, ?)", bound, orphan);
        imageService.cleanupOrphans();

        assertEquals(noticeId, boundNoticeId(bound));
        assertTrue(imageStore.keys().contains(boundKey));
        assertEquals(0, imageRowCountFor(orphan));
        assertFalse(imageStore.keys().contains(orphanKey));

        // 新上传的未绑定图片不受影响（不足 24 小时）。
        long fresh = upload(adminToken(), "fresh.png", "image/png", pngBytes(10));
        imageService.cleanupOrphans();
        assertEquals(1, imageRowCountFor(fresh));
        assertNotNull(objectKeyOf(fresh));
    }


    /**
     * 上传事务边界（#511，中 65/低 229i）：对象存储 put 必须在数据库事务外执行，元数据落库
     * 失败时补偿删除已上传对象，不留孤儿对象也不留元数据行。
     */
    @Test
    void uploadWritesObjectOutsideDbTransactionAndCompensatesOnDbFailure() throws Exception {
        upload(adminToken(), "tx.png", "image/png", pngBytes(8));
        assertFalse(imageStore.putTransactionFlags().isEmpty(), "上传必须写入对象存储");
        assertTrue(imageStore.putTransactionFlags().stream().noneMatch(Boolean::booleanValue),
                "对象存储 put 不得在数据库事务内执行");

        imageStore.clear();
        jdbcTemplate.update("DELETE FROM oa_notice_image");
        jdbcTemplate.execute("ALTER TABLE oa_notice_image ADD CONSTRAINT chk_notice_image_reject "
                + "CHECK (content_type <> 'image/png')");
        try {
            assertThrows(RuntimeException.class, () -> imageService.upload(1L,
                    new MockMultipartFile("file", "fail.png", "image/png", pngBytes(8))));
            assertTrue(imageStore.keys().isEmpty(), "元数据保存失败时必须删除已上传的对象");
            assertEquals(0, imageRowCount(), "元数据保存失败不得留下新行");
        } finally {
            jdbcTemplate.execute("ALTER TABLE oa_notice_image DROP CONSTRAINT chk_notice_image_reject");
        }
    }

    /**
     * 回绑先校验后写（#511，ADR 0033）：在外层事务里捕获 rebind 的 201，旧实现先解绑再校验，
     * 解绑会随外层提交落库；新实现校验失败时已有绑定与正文保持原样。
     */
    @Test
    void rejectedRebindKeepsExistingBindingsAndContentIntact() throws Exception {
        long first = upload(adminToken(), "keep.png", "image/png", pngBytes(8));
        String firstUrl = "/admin/notices/images/" + first;
        long noticeId = createNoticeWithImages(adminToken(), "保绑定", firstUrl);
        assertEquals(noticeId, boundNoticeId(first));

        queryCounter.reset();
        BusinessException rejected = assertThrows(BusinessException.class,
                () -> imageService.rebind(1L, noticeId, Set.of(999999L)));
        assertEquals(201, rejected.getCode());
        assertEquals("公告图片不存在", rejected.getMessage());
        assertEquals(1, queryCounter.count(),
                "被拒绝的 rebind 必须在校验阶段短路，不得先查询既有绑定或解绑");
        assertEquals(noticeId, boundNoticeId(first), "被拒绝的 rebind 不得先解绑既有图片");

        mockMvc.perform(put("/admin/system/notices/" + noticeId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(noticeJson("被拒更新", 2,
                                "<p><img src=\"/admin/notices/images/999999\"></p>")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("公告图片不存在"));
        assertEquals(noticeId, boundNoticeId(first));
        assertEquals("保绑定", jdbcTemplate.queryForObject(
                "SELECT title FROM oa_notice WHERE id = ?", String.class, noticeId));
        assertEquals("<p>正文</p><img src=\"" + firstUrl + "\">", storedContent(noticeId));
    }

    /**
     * 条件绑定并发（#511）：同一张未绑定图片被两个公告同时引用时，至多一个绑定成功；
     * 失败方 201「公告图片已被使用」并回滚其公告，图片绑定到唯一获胜公告。
     */
    @Test
    void concurrentCreateWithSameImageBindsAtMostOnce() throws Exception {
        long imageId = upload(adminToken(), "shared.png", "image/png", pngBytes(16));
        String url = "/admin/notices/images/" + imageId;

        List<Throwable> errors = runConcurrentlyUnderRowLock("oa_notice_image", imageId, List.of(
                () -> noticeService.create(1L, noticeRequest("并发绑图一", 1,
                        "<p><img src=\"" + url + "\"></p>")),
                () -> noticeService.create(1L, noticeRequest("并发绑图二", 1,
                        "<p><img src=\"" + url + "\"></p>"))));

        int succeeded = 0;
        int conflicted = 0;
        for (Throwable error : errors) {
            if (error == null) {
                succeeded++;
            } else if (error instanceof BusinessException exception
                    && exception.getCode() == 201
                    && "公告图片已被使用".equals(exception.getMessage())) {
                conflicted++;
            } else {
                throw new AssertionError("意外异常", error);
            }
        }
        assertEquals(1, succeeded, "同一张图片只能被一个公告绑定成功");
        assertEquals(1, conflicted, "另一个公告必须收到 201「公告图片已被使用」");
        long boundNotice = boundNoticeId(imageId);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_notice WHERE is_deleted = 0", Integer.class),
                "绑定失败的公告创建必须整体回滚");
        assertNotNull(boundNotice);
        assertTrue(storedContent(boundNotice).contains(url), "图片必须绑定在获胜公告上");
    }

    /**
     * 孤儿清理行 CAS 与删对象顺序（#511）：清理候选被并发绑定后，清理必须删除 0 行并保留对象；
     * 旧实现先删对象且无条件删行，会留下被绑定公告的裂图。
     */
    @Test
    void orphanCleanupKeepsObjectWhenRowIsConcurrentlyBound() throws Exception {
        long orphan = upload(adminToken(), "orphan-race.png", "image/png", pngBytes(9));
        long noticeId = createNoticeWithImages(adminToken(), "并发绑定公告");
        String orphanKey = objectKeyOf(orphan);
        jdbcTemplate.update("UPDATE oa_notice_image SET update_time = DATEADD('HOUR', -25, CURRENT_TIMESTAMP) "
                + "WHERE id = ?", orphan);

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService holderPool = Executors.newSingleThreadExecutor();
        ExecutorService cleanupPool = Executors.newSingleThreadExecutor();
        Future<?> holder = null;
        try {
            holder = holderPool.submit(() -> transaction.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject(
                        "SELECT id FROM oa_notice_image WHERE id = ? FOR UPDATE", Long.class, orphan);
                locked.countDown();
                ConcurrencyContractSupport.await(release);
                jdbcTemplate.update("UPDATE oa_notice_image SET notice_id = ?, update_time = CURRENT_TIMESTAMP "
                        + "WHERE id = ?", noticeId, orphan);
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS), "图片行锁未持有");

            Future<?> cleanup = cleanupPool.submit(() -> imageService.cleanupOrphans());
            ConcurrencyContractSupport.awaitBlockedStatement(
                    jdbcTemplate, "OA_NOTICE_IMAGE", "孤儿清理");
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            cleanup.get(20, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            holderPool.shutdownNow();
            cleanupPool.shutdownNow();
            holderPool.awaitTermination(10, TimeUnit.SECONDS);
            cleanupPool.awaitTermination(10, TimeUnit.SECONDS);
            if (holder != null) {
                try {
                    holder.get(10, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // 清理阶段只负责释放行锁。
                }
            }
        }

        assertEquals(noticeId, boundNoticeId(orphan), "清理必须 CAS 只删仍未绑定的行");
        assertTrue(imageStore.keys().contains(orphanKey), "被并发绑定的图片对象不得被清理");
    }

    /**
     * 图片回绑批量（#511）：绑定/解绑的 SQL 准备次数不随图片数增长（旧实现逐张 getById/bind/unbind）。
     */
    @Test
    void rebindLoadsAndUpdatesImagesInBatch() throws Exception {
        long[] images = new long[5];
        for (int index = 0; index < images.length; index++) {
            images[index] = upload(adminToken(), "batch-" + index + ".png", "image/png", pngBytes(8 + index));
        }
        long noticeA = createNoticeWithImages(adminToken(), "批量绑定一");
        long noticeB = createNoticeWithImages(adminToken(), "批量绑定二");

        queryCounter.reset();
        imageService.rebind(1L, noticeA, Set.of(images[0]));
        int oneImageStatements = queryCounter.count();

        queryCounter.reset();
        imageService.rebind(1L, noticeB, Set.of(images[1], images[2], images[3], images[4]));
        int fourImageStatements = queryCounter.count();
        assertEquals(oneImageStatements, fourImageStatements,
                "图片回绑应按批加载与绑定，SQL 准备次数不随图片数增长");
        assertEquals(noticeA, boundNoticeId(images[0]));
        for (int index = 1; index < images.length; index++) {
            assertEquals(noticeB, boundNoticeId(images[index]));
        }

        queryCounter.reset();
        imageService.rebind(1L, noticeA, Set.of());
        int oneUnbindStatements = queryCounter.count();

        queryCounter.reset();
        imageService.rebind(1L, noticeB, Set.of());
        int fourUnbindStatements = queryCounter.count();
        assertEquals(oneUnbindStatements, fourUnbindStatements,
                "图片解绑应一条语句批量完成，SQL 准备次数不随图片数增长");
        for (long image : images) {
            assertNull(boundNoticeId(image));
        }
    }

    private NoticeRequest noticeRequest(String title, int type, String content) {
        NoticeRequest request = new NoticeRequest();
        request.setTitle(title);
        request.setType(type);
        request.setContent(content);
        return request;
    }

    private List<Throwable> runConcurrentlyUnderRowLock(String table, long rowId, List<Runnable> actions)
            throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch holderLocked = new CountDownLatch(1);
        CountDownLatch releaseHolder = new CountDownLatch(1);
        CountDownLatch ready = new CountDownLatch(actions.size());
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService holderPool = Executors.newSingleThreadExecutor();
        ExecutorService actionPool = Executors.newFixedThreadPool(actions.size());
        Future<?> holder = null;
        try {
            holder = holderPool.submit(() -> transaction.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject(
                        "SELECT id FROM " + table + " WHERE id = ? FOR UPDATE", Long.class, rowId);
                holderLocked.countDown();
                ConcurrencyContractSupport.await(releaseHolder);
            }));
            assertTrue(holderLocked.await(10, TimeUnit.SECONDS), table + " 行锁未持有");

            List<Future<Throwable>> futures = new ArrayList<>();
            for (Runnable action : actions) {
                futures.add(actionPool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        action.run();
                        return null;
                    } catch (Throwable error) {
                        return error;
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "并发线程未就绪");
            start.countDown();
            awaitBlockedSessions(table, actions.size());
            releaseHolder.countDown();
            holder.get(10, TimeUnit.SECONDS);
            List<Throwable> errors = new ArrayList<>();
            for (Future<Throwable> future : futures) {
                errors.add(future.get(20, TimeUnit.SECONDS));
            }
            return errors;
        } finally {
            releaseHolder.countDown();
            holderPool.shutdownNow();
            actionPool.shutdownNow();
            holderPool.awaitTermination(10, TimeUnit.SECONDS);
            actionPool.awaitTermination(10, TimeUnit.SECONDS);
            if (holder != null) {
                try {
                    holder.get(10, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // 清理阶段只负责释放行锁。
                }
            }
        }
    }

    private void awaitBlockedSessions(String table, int expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        String pattern = "%" + table.toUpperCase(java.util.Locale.ROOT) + "%";
        while (System.nanoTime() < deadline) {
            Integer blocked = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS "
                            + "WHERE BLOCKER_ID IS NOT NULL AND EXECUTING_STATEMENT IS NOT NULL "
                            + "AND UPPER(EXECUTING_STATEMENT) LIKE ?",
                    Integer.class, pattern);
            if (blocked != null && blocked >= expected) {
                return;
            }
            Thread.yield();
        }
        throw new AssertionError("并发写未进入 " + table + " 行锁等待");
    }

    private void expectUploadCode(String contentType, byte[] content, int code, String message)
            throws Exception {
        mockMvc.perform(multipart("/admin/system/notices/images")
                        .file(new MockMultipartFile("file", "sample", contentType, content))
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").value(message));
    }

    private void expectUploadCode(String token, int code) throws Exception {
        mockMvc.perform(multipart("/admin/system/notices/images")
                        .file(new MockMultipartFile("file", "sample.png", "image/png", pngBytes(8)))
                        .header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(code));
    }

    private void expectUploadCode(String token, int code, String message) throws Exception {
        mockMvc.perform(multipart("/admin/system/notices/images")
                        .file(new MockMultipartFile("file", "sample.png", "image/png", pngBytes(8)))
                        .header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").value(message));
    }

    private long upload(String token, String fileName, String contentType, byte[] content) throws Exception {
        MvcResult result = mockMvc.perform(multipart("/admin/system/notices/images")
                        .file(new MockMultipartFile("file", fileName, contentType, content))
                        .header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        Number id = JsonPath.read(result.getResponse().getContentAsString(), "$.data.id");
        return id.longValue();
    }

    private long createNoticeWithImages(String token, String title, String... imageUrls) throws Exception {
        StringBuilder content = new StringBuilder("<p>正文</p>");
        for (String imageUrl : imageUrls) {
            content.append("<img src=\"").append(imageUrl).append("\">");
        }
        MvcResult result = mockMvc.perform(post("/admin/system/notices")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(noticeJson(title, 1, content.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        Number id = JsonPath.read(result.getResponse().getContentAsString(), "$.data.id");
        return id.longValue();
    }

    private String noticeJson(String title, int type, String content) {
        return "{\"title\":\"" + title + "\",\"type\":" + type
                + ",\"content\":\"" + content.replace("\"", "\\\"") + "\"}";
    }

    private Long boundNoticeId(long imageId) {
        return jdbcTemplate.queryForObject(
                "SELECT notice_id FROM oa_notice_image WHERE id = ?", Long.class, imageId);
    }

    private String storedContent(long noticeId) {
        return jdbcTemplate.queryForObject(
                "SELECT content FROM oa_notice WHERE id = ?", String.class, noticeId);
    }

    private String objectKeyOf(long imageId) {
        return jdbcTemplate.queryForObject(
                "SELECT object_key FROM oa_notice_image WHERE id = ?", String.class, imageId);
    }

    private int imageRowCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_notice_image", Integer.class);
    }

    private int imageRowCountFor(long imageId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_notice_image WHERE id = ?", Integer.class, imageId);
    }

    private String adminToken() {
        return authTokens.token(1L, "admin");
    }

    private String token(long userId, String username) {
        return authTokens.token(userId, username);
    }

    private void insertUser(long id, String username) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, ?, '', ?, 1, 0)", id, username, username);
    }

    private byte[] pngBytes(int size) {
        byte[] content = new byte[Math.max(size, 8)];
        System.arraycopy(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}, 0, content, 0, 8);
        Arrays.fill(content, 8, content.length, (byte) 1);
        return content;
    }

    private byte[] jpegBytes() {
        return new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3};
    }

    private void cleanFixtures() {
        jdbcTemplate.update("DELETE FROM oa_notice_read");
        jdbcTemplate.update("DELETE FROM oa_notice_image");
        jdbcTemplate.update("DELETE FROM oa_notice");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 801 AND 899");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id BETWEEN 401 AND 499");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 801 AND 899");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id BETWEEN 401 AND 499");
        jdbcTemplate.execute("ALTER TABLE oa_notice ALTER COLUMN id RESTART WITH 6500");
        jdbcTemplate.execute("ALTER TABLE oa_notice_image ALTER COLUMN id RESTART WITH 6500");
    }

    @TestConfiguration
    static class ImageStoreConfig {

        @Bean
        @Primary
        TestNoticeImageStore testNoticeImageStore() {
            return new TestNoticeImageStore();
        }
    }

    static class TestNoticeImageStore implements NoticeImageStore {

        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
        private final List<Boolean> putTransactionFlags = new CopyOnWriteArrayList<>();

        @Override
        public void put(String objectKey, byte[] content, String contentType) {
            putTransactionFlags.add(TransactionSynchronizationManager.isActualTransactionActive());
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
            putTransactionFlags.clear();
        }

        List<Boolean> putTransactionFlags() {
            return List.copyOf(putTransactionFlags);
        }

        java.util.Set<String> keys() {
            return objects.keySet();
        }
    }
}
