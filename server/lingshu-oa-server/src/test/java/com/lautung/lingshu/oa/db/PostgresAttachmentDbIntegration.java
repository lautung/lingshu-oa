package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
import com.lautung.lingshu.oa.support.PostgresTestFixtures;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 附件与对象存储在真实 PostgreSQL + 真实 MinIO 上的 HTTP 合同（#639 T05 / #645）。
 *
 * <p>覆盖：预签名直传（PUT 到真实 MinIO）→ complete 转永久对象 → 授权下载与无权拒绝 →
 * 业务附件解绑/文档删除的对象清理 → 失败回滚（complete 校验失败、事务回滚后对象补偿、
 * 过期 pending 清理）。MinIO 镜像与 compose.yaml 相同，按随机端口启动、用完停止。
 */
@PostgresDbIntegrationTest
class PostgresAttachmentDbIntegration {

    private static final String MINIO_IMAGE = "bitnamilegacy/minio:2025.7.23-debian-12-r5@sha256:6dabb4a2088c9a79908de3bc05f4586c23ad2182c8908e7e3acbf61c1467fb20";
    private static final String BUCKET = "lingshu-oa-attachments-pg-it";
    private static final String ACCESS_KEY = "pg-it-access-key";
    private static final String SECRET_KEY = "pg-it-secret-key";
    private static final long DEPT = 3980L;
    private static final long SPACE_ADMIN = 39810L;
    private static final long EDITOR = 39811L;
    private static final long READER = 39812L;
    private static final long OUTSIDER = 39813L;

    private static GenericContainer<?> minio;
    private static String endpoint;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        startMinio();
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_attachment_it");
        registry.add("lingshu.oa.attachments.endpoint", () -> endpoint);
        registry.add("lingshu.oa.attachments.public-endpoint", () -> endpoint);
        registry.add("lingshu.oa.attachments.bucket", () -> BUCKET);
        registry.add("lingshu.oa.attachments.region", () -> "us-east-1");
        registry.add("lingshu.oa.attachments.access-key", () -> ACCESS_KEY);
        registry.add("lingshu.oa.attachments.secret-key", () -> SECRET_KEY);
    }

    private static synchronized void startMinio() {
        if (minio != null) {
            return;
        }
        GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(MINIO_IMAGE))
                .withExposedPorts(9000, 9001)
                .withEnv("MINIO_ROOT_USER", ACCESS_KEY)
                .withEnv("MINIO_ROOT_PASSWORD", SECRET_KEY)
                .withEnv("MINIO_API_CORS_ALLOW_ORIGIN", "*")
                .withCreateContainerCmdModifier(cmd -> {
                    cmd.withUser("1001:0");
                    cmd.withEntrypoint("/opt/bitnami/minio/bin/minio");
                    cmd.withCmd("server", "/bitnami/minio/data",
                            "--console-address", ":9001",
                            "--certs-dir", "/opt/bitnami/minio/tmp/certs");
                })
                .waitingFor(Wait.forHttp("/minio/health/live")
                        .forPort(9000)
                        .forStatusCode(200)
                        .withStartupTimeout(Duration.ofSeconds(60)));
        container.start();
        minio = container;
        endpoint = "http://" + container.getHost() + ":" + container.getMappedPort(9000);
        try (S3Client bootstrap = S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY)))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build()) {
            bootstrap.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build());
        }
    }

    @AfterAll
    static void stopMinio() {
        if (minio != null) {
            minio.stop();
            minio = null;
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private AttachmentService attachmentService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private S3Client s3Client;

    private long docId;

    private final HttpClient httpClient = HttpClient.newHttpClient();

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        clearBucket();
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, "
                + "is_deleted) VALUES (?, 0, ?, ?, 1, 1, 0)", DEPT, ",0," + DEPT + ",", "PGATT部门");
        insertUser(SPACE_ADMIN, "pgatt_admin", "空间管理员", DEPT);
        insertUser(EDITOR, "pgatt_editor", "编辑", DEPT);
        insertUser(READER, "pgatt_reader", "只读", DEPT);
        insertUser(OUTSIDER, "pgatt_outsider", "旁人", null);
        long spaceId = jdbcTemplate.queryForObject(
                "INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                        + "VALUES ('PGATT空间', 'RESTRICTED', ?, 1, 0, 0) RETURNING id",
                Long.class, SPACE_ADMIN);
        insertSpaceMember(spaceId, SPACE_ADMIN, "ADMIN");
        insertSpaceMember(spaceId, EDITOR, "EDIT");
        insertSpaceMember(spaceId, READER, "READ");
        docId = jdbcTemplate.queryForObject(
                "INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, content, status, "
                        + "sort_no, created_by, updated_by, publish_time, create_time, update_time, "
                        + "is_deleted) VALUES (?, 0, ',0,', 'DOC', 'PGATT文档', '<p>正文</p>', 1, 0, "
                        + "?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0) RETURNING id",
                Long.class, spaceId, EDITOR, EDITOR);
    }

    @AfterEach
    void cleanFixtures() {
        resetFixtures();
        clearBucket();
    }

    @Test
    void uploadAuthorizedDownloadAndBusinessUnbindRemoveObjectsOnRealMinio() throws Exception {
        String editor = token(EDITOR, "pgatt_editor");
        String reader = token(READER, "pgatt_reader");
        String outsider = token(OUTSIDER, "pgatt_outsider");
        byte[] content = "%PDF-1.4 PGATT real minio payload".getBytes(StandardCharsets.UTF_8);

        long attachmentId = grantUpload(editor, "{\"businessType\":\"kb.doc\",\"businessId\":"
                + docId + ",\"fileName\":\"pgatt.pdf\",\"contentType\":\"application/pdf\","
                + "\"sizeBytes\":" + content.length + "}");
        String uploadUrl = lastUploadUrl;
        String pendingKey = objectKeyOf(attachmentId);
        assertTrue(pendingKey.startsWith("pending/"), "新上传应落在 pending/ 前缀: " + pendingKey);
        assertEquals(Attachment.UPLOADING, statusOf(attachmentId));

        HttpResponse<byte[]> put = httpClient.send(HttpRequest.newBuilder(URI.create(uploadUrl))
                        .header("Content-Type", "application/pdf")
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(content))
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, put.statusCode(), "预签名 PUT 到 MinIO 应成功");
        assertTrue(objectExists(pendingKey), "直传后 MinIO 应存在 pending 对象");
        assertEquals("application/pdf", headContentType(pendingKey));

        mockMvc.perform(post("/admin/attachments/" + attachmentId + "/complete").header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.fileName").value("pgatt.pdf"));
        assertEquals(Attachment.ATTACHED, statusOf(attachmentId));
        String permanentKey = objectKeyOf(attachmentId);
        assertTrue(permanentKey.startsWith("attachments/"), "完成后应转为永久对象: " + permanentKey);
        assertFalse(objectExists(pendingKey), "提交后临时 pending 对象应被清理");
        assertTrue(objectExists(permanentKey), "确认后永久对象应存在");
        assertEquals(new String(content, StandardCharsets.UTF_8), objectText(permanentKey));

        // 业务读权：空间 READ 可列可下载；空间外成员 205 拒绝。
        mockMvc.perform(get("/admin/attachments/businesses/kb.doc/" + docId).header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value((int) attachmentId))
                .andExpect(jsonPath("$.data[0].fileName").value("pgatt.pdf"));
        mockMvc.perform(get("/admin/attachments/businesses/kb.doc/" + docId).header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        MvcResult grant = mockMvc.perform(post("/admin/attachments/businesses/kb.doc/" + docId + "/"
                        + attachmentId + "/download-url")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.downloadUrl").isNotEmpty())
                .andReturn();
        String downloadUrl = JsonPath.read(
                grant.getResponse().getContentAsString(), "$.data.downloadUrl");
        HttpResponse<byte[]> download = httpClient.send(HttpRequest.newBuilder(URI.create(downloadUrl))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, download.statusCode(), "预签名 GET 从 MinIO 下载应成功");
        assertEquals(new String(content, StandardCharsets.UTF_8),
                new String(download.body(), StandardCharsets.UTF_8));
        assertTrue(download.headers().firstValue("Content-Disposition").orElse("")
                .toLowerCase().contains("attachment"));
        mockMvc.perform(post("/admin/attachments/businesses/kb.doc/" + docId + "/" + attachmentId
                        + "/download-url")
                        .header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        // 解绑：READ 不能移除，EDIT 移除后软删元数据并按引用计数物理删对象。
        mockMvc.perform(delete("/admin/attachments/businesses/kb.doc/" + docId + "/" + attachmentId)
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(delete("/admin/attachments/businesses/kb.doc/" + docId + "/" + attachmentId)
                        .header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(Attachment.DELETED, statusOf(attachmentId));
        assertFalse(objectExists(permanentKey), "解绑后无引用对象应从 MinIO 删除");

        // 删除文档：软删业务附件并在 afterCommit 删除对应对象。
        long secondId = uploadAndComplete(editor, docId, "pgatt-second.pdf",
                "second attachment".getBytes(StandardCharsets.UTF_8));
        String secondKey = objectKeyOf(secondId);
        assertTrue(objectExists(secondKey));
        mockMvc.perform(delete("/admin/kb/work/docs/" + docId).header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(Attachment.DELETED, statusOf(secondId));
        assertFalse(objectExists(secondKey), "删文档后关联附件对象应被清理");

        // 草稿附件：complete 后仍为 PENDING；删除待发起附件同步清理 pending 对象。
        String draftId = UUID.randomUUID().toString();
        long draftAttachment = grantUpload(editor, "{\"draftId\":\"" + draftId
                + "\",\"fileName\":\"pgatt-draft.pdf\",\"contentType\":\"application/pdf\","
                + "\"sizeBytes\":" + content.length + "}");
        String draftUploadUrl = lastUploadUrl;
        String draftKey = objectKeyOf(draftAttachment);
        HttpResponse<byte[]> draftPut = httpClient.send(HttpRequest.newBuilder(URI.create(draftUploadUrl))
                        .header("Content-Type", "application/pdf")
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(content))
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, draftPut.statusCode());
        mockMvc.perform(post("/admin/attachments/" + draftAttachment + "/complete")
                        .header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(Attachment.PENDING, statusOf(draftAttachment));
        assertTrue(objectExists(draftKey));
        mockMvc.perform(delete("/admin/attachments/pending/" + draftAttachment).header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(Attachment.DELETED, statusOf(draftAttachment));
        assertFalse(objectExists(draftKey), "删除待发起附件应清理 pending 对象");
    }

    @Test
    void failedCompleteAndRolledBackCompleteLeaveNoDirtyObjectsOnRealMinio() throws Exception {
        String editor = token(EDITOR, "pgatt_editor");
        byte[] declared = "0123456789".getBytes(StandardCharsets.UTF_8);
        byte[] actual = "0123456789-extra".getBytes(StandardCharsets.UTF_8);

        // complete 校验失败：对象大小与登记不符 → 201，元数据保持 UPLOADING，不生成永久对象。
        long mismatchId = grantUpload(editor, "{\"businessType\":\"kb.doc\",\"businessId\":"
                + docId + ",\"fileName\":\"pgatt-mismatch.pdf\",\"contentType\":\"application/pdf\","
                + "\"sizeBytes\":" + declared.length + "}");
        String mismatchPending = objectKeyOf(mismatchId);
        HttpResponse<byte[]> mismatchPut = httpClient.send(
                HttpRequest.newBuilder(URI.create(lastUploadUrl))
                        .header("Content-Type", "application/pdf")
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(actual))
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, mismatchPut.statusCode());
        mockMvc.perform(post("/admin/attachments/" + mismatchId + "/complete").header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("附件内容与登记信息不一致"));
        assertEquals(Attachment.UPLOADING, statusOf(mismatchId));
        assertEquals(mismatchPending, objectKeyOf(mismatchId));
        assertTrue(objectExists(mismatchPending));
        assertFalse(objectExists(permanentKeyOf(mismatchId)), "校验失败不得残留永久对象");

        // complete 在事务中成功执行后回滚：DB 回到 UPLOADING，复制出的永久对象必须被补偿删除。
        long rollbackId = grantUpload(editor, "{\"businessType\":\"kb.doc\",\"businessId\":"
                + docId + ",\"fileName\":\"pgatt-rollback.pdf\",\"contentType\":\"application/pdf\","
                + "\"sizeBytes\":" + declared.length + "}");
        String rollbackPending = objectKeyOf(rollbackId);
        HttpResponse<byte[]> rollbackPut = httpClient.send(
                HttpRequest.newBuilder(URI.create(lastUploadUrl))
                        .header("Content-Type", "application/pdf")
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(declared))
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, rollbackPut.statusCode());

        SysUser editorUser = new SysUser();
        editorUser.setId(EDITOR);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            attachmentService.completeUpload(editorUser, rollbackId);
            status.setRollbackOnly();
        });

        assertEquals(Attachment.UPLOADING, statusOf(rollbackId),
                "事务回滚后元数据应保持 UPLOADING");
        assertEquals(rollbackPending, objectKeyOf(rollbackId));
        assertTrue(objectExists(rollbackPending), "回滚不得删除临时 pending 对象");
        assertFalse(objectExists(permanentKeyOf(rollbackId)),
                "事务回滚后复制出的永久对象必须被清理");

        // 回滚后仍可重试：再次 complete 成功转 ATTACHED，永久对象存在、临时对象清理。
        mockMvc.perform(post("/admin/attachments/" + rollbackId + "/complete").header("token", editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(Attachment.ATTACHED, statusOf(rollbackId));
        assertTrue(objectExists(permanentKeyOf(rollbackId)));
        assertFalse(objectExists(rollbackPending));
    }

    @Test
    void expiredPendingCleanupRemovesMetadataAndObjectOnRealMinio() throws Exception {
        String editor = token(EDITOR, "pgatt_editor");
        byte[] content = "expired pending".getBytes(StandardCharsets.UTF_8);
        String draftId = UUID.randomUUID().toString();
        long attachmentId = grantUpload(editor, "{\"draftId\":\"" + draftId
                + "\",\"fileName\":\"pgatt-expired.pdf\",\"contentType\":\"application/pdf\","
                + "\"sizeBytes\":" + content.length + "}");
        String pendingKey = objectKeyOf(attachmentId);
        HttpResponse<byte[]> put = httpClient.send(
                HttpRequest.newBuilder(URI.create(lastUploadUrl))
                        .header("Content-Type", "application/pdf")
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(content))
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, put.statusCode());
        assertTrue(objectExists(pendingKey));

        jdbcTemplate.update("UPDATE oa_attachment SET create_time = ? WHERE id = ?",
                Timestamp.valueOf(LocalDate.now().minusDays(2).atTime(12, 0)), attachmentId);
        attachmentService.cleanupExpiredPending();

        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_attachment WHERE id = ? AND is_deleted = 0",
                Integer.class, attachmentId));
        assertFalse(objectExists(pendingKey), "过期待清理附件对象应从 MinIO 删除");
    }

    private long grantUpload(String token, String body) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.uploadUrl").isNotEmpty())
                .andReturn();
        String response = result.getResponse().getContentAsString();
        lastUploadUrl = (String) JsonPath.read(response, "$.data.uploadUrl");
        return ((Number) JsonPath.read(response, "$.data.attachmentId")).longValue();
    }

    private long uploadAndComplete(String token, long businessId, String fileName, byte[] content)
            throws Exception {
        long id = grantUpload(token, "{\"businessType\":\"kb.doc\",\"businessId\":" + businessId
                + ",\"fileName\":\"" + fileName + "\",\"contentType\":\"application/pdf\","
                + "\"sizeBytes\":" + content.length + "}");
        HttpResponse<byte[]> put = httpClient.send(
                HttpRequest.newBuilder(URI.create(lastUploadUrl))
                        .header("Content-Type", "application/pdf")
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(content))
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, put.statusCode());
        mockMvc.perform(post("/admin/attachments/" + id + "/complete").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return id;
    }

    private boolean objectExists(String key) {
        try {
            s3Client.headObject(HeadObjectRequest.builder().bucket(BUCKET).key(key).build());
            return true;
        } catch (NoSuchKeyException missing) {
            return false;
        } catch (S3Exception error) {
            if (error.statusCode() == 404) {
                return false;
            }
            throw error;
        }
    }

    private String headContentType(String key) {
        return s3Client.headObject(HeadObjectRequest.builder().bucket(BUCKET).key(key).build())
                .contentType();
    }

    private String objectText(String key) {
        byte[] bytes = s3Client.getObjectAsBytes(GetObjectRequest.builder()
                .bucket(BUCKET).key(key).build()).asByteArray();
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private void clearBucket() {
        ListObjectsV2Response listed = s3Client.listObjectsV2(builder -> builder.bucket(BUCKET));
        for (S3Object object : listed.contents()) {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(BUCKET).key(object.key()).build());
        }
    }

    private String objectKeyOf(long attachmentId) {
        return jdbcTemplate.queryForObject(
                "SELECT object_key FROM oa_attachment WHERE id = ?", String.class, attachmentId);
    }

    private String permanentKeyOf(long attachmentId) {
        String storageId = jdbcTemplate.queryForObject(
                "SELECT storage_id FROM oa_attachment WHERE id = ?", String.class, attachmentId);
        return "attachments/" + storageId;
    }

    private String statusOf(long attachmentId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM oa_attachment WHERE id = ?", String.class, attachmentId);
    }

    private void insertUser(long id, String username, String name, Long deptId) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, dept_id, status, "
                + "is_deleted) VALUES (?, ?, '', ?, ?, 1, 0)", id, username, name, deptId);
    }

    private void insertSpaceMember(long spaceId, long userId, String role) {
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, ?)", spaceId, userId, role);
    }

    private String token(long userId, String username) {
        return PostgresTestFixtures.token(authTokens, userId, username);
    }

    private String lastUploadUrl;

    private void resetFixtures() {
        jdbcTemplate.update("DELETE FROM oa_attachment");
        jdbcTemplate.update("DELETE FROM kb_image");
        jdbcTemplate.update("DELETE FROM kb_doc_member");
        jdbcTemplate.update("DELETE FROM kb_doc_version");
        jdbcTemplate.update("DELETE FROM kb_doc");
        jdbcTemplate.update("DELETE FROM kb_space_member");
        jdbcTemplate.update("DELETE FROM kb_space");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id IN (?, ?, ?, ?)",
                SPACE_ADMIN, EDITOR, READER, OUTSIDER);
        jdbcTemplate.update("DELETE FROM sys_dept WHERE id = ?", DEPT);
    }
}
