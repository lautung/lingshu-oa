package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.demo.DemoApprovalArtifact;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessType;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.controller.OaProcessTemplateController;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.process.service.OaProcessService;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.BusinessTemplateBindingVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.springframework.dao.DataIntegrityViolationException;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.FileSystemException;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import com.lautung.lingshu.oa.support.FlowableContractSupport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql"})
public class ApprovalTemplateContractTest {

    private static final int 审批中 = 1;

    @Autowired
    private ApprovalTemplate approvalTemplate;

    @Autowired
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private OaProcessTemplateController processTemplateController;

    @Autowired
    private Approval approval;

    @Autowired
    private ApprovalListReader approvalListReader;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TaskService taskService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private OaProcessService processService;

    @BeforeEach
    public void deployPublishedTemplateEngineDefinition() throws IOException {
        LoginUserInfoHelper.removeUserId();
        LoginUserInfoHelper.removeUsername();
        copyProcessZip("processes/qingjia.zip");
        copyProcessZip("processes/bingjia.zip");
        clearEngineInstances();
        if (repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey("approvalTwoStep")
                .count() == 0) {
            repositoryService.createDeployment()
                    .addClasspathResource("process/approval-two-step.bpmn20.xml")
                    .deploy();
        }
    }

    @AfterEach
    public void clearTestState() {
                FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
LoginUserInfoHelper.removeUserId();
        LoginUserInfoHelper.removeUsername();
        clearEngineDefinitions("uploadedApproval");
        clearEngineDefinitions("demoApproval");
        jdbcTemplate.update("DELETE FROM oa_business_template");
    }

    @Test
    public void saveUnpublishedStaysWritableAndReadable() {
        ProcessTemplate saved = save病假申请();

        assertTrue(approvalTemplate.canWrite(saved.getId()));
        assertEquals("病假申请", approvalTemplate.read(saved.getId()).getName());
    }

    @Test
    public void saveUnpublishedIgnoresCaller已发布() {
        ProcessTemplate template = 病假申请();
        template.setStatus(1);

        approvalTemplate.saveUnpublished(template);

        assertTrue(approvalTemplate.canWrite(template.getId()));
    }

    @Test
    public void findPageIncludes未发布And已发布() {
        ProcessTemplate unpublished = save病假申请();

        IPage<ProcessTemplate> page = approvalTemplate.findPage(new Page<>(1, 20));
        List<Long> ids = page.getRecords().stream().map(ProcessTemplate::getId).toList();

        assertTrue(ids.contains(1L));
        assertTrue(ids.contains(unpublished.getId()));
        assertEquals("暂不可发起，需核实原审批内容",
                page.getRecords().stream().filter(item -> item.getId().equals(1L)).findFirst().orElseThrow()
                        .getAvailabilityMessage());
        assertTrue(approvalTemplate.canWrite(unpublished.getId()));
        assertEquals("请假", page.getRecords().stream()
                .filter(item -> unpublished.getId().equals(item.getId()))
                .findFirst()
                .orElseThrow()
                .getProcessTypeName());
    }

    @Test
    public void findStartableOnly已发布GroupedBy审批类型() {
        ProcessTemplate unpublished = save病假申请();

        List<ProcessType> groups = approvalTemplate.findStartable();

        assertTrue(groups.isEmpty());

        approvalTemplate.publish(unpublished.getId(), approvalTemplate.read(unpublished.getId()).getRevision());

        List<ProcessType> afterPublish = approvalTemplate.findStartable();
        assertTrue(afterPublish.stream().noneMatch(group -> "加班".equals(group.getName())));
        ProcessType leaveAfter = afterPublish.stream()
                .filter(group -> "请假".equals(group.getName()))
                .findFirst()
                .orElseThrow();
        List<Long> idsAfter = leaveAfter.getProcessTemplateList().stream()
                .map(ProcessTemplate::getId)
                .toList();
        assertTrue(idsAfter.contains(unpublished.getId()));
        assertFalse(idsAfter.contains(3L));
        assertFalse(idsAfter.contains(4L));
    }

    @Test
    public void templateListAndStartableKeepShapeAndFilteringAcrossTypes() throws Exception {
        ProcessTemplate publishedLeave = save病假申请();
        approvalTemplate.publish(publishedLeave.getId(), approvalTemplate.read(publishedLeave.getId()).getRevision());

        ApprovalTemplate.UploadedProcessDefinition uploaded = approvalTemplate.uploadProcessDefinition(
                new MockMultipartFile("file", "overtimeContract.zip", "application/zip",
                        processDefinitionZip("overtimeContract", "加班审批")));
        ProcessTemplate publishedOvertime = new ProcessTemplate();
        publishedOvertime.setName("加班申请");
        publishedOvertime.setProcessTypeId(2L);
        publishedOvertime.setProcessDefinitionKey(uploaded.processDefinitionKey());
        publishedOvertime.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(publishedOvertime);
        approvalTemplate.publish(publishedOvertime.getId(), approvalTemplate.read(publishedOvertime.getId()).getRevision());

        IPage<ProcessTemplate> page = approvalTemplate.findPage(new Page<>(1, 50));
        ProcessTemplate leaveRow = row(page, publishedLeave.getId());
        assertEquals("请假", leaveRow.getProcessTypeName());
        assertTrue(leaveRow.getAvailableForInitiation());
        assertNull(leaveRow.getAvailabilityMessage());

        ProcessTemplate overtimeRow = row(page, publishedOvertime.getId());
        assertEquals("加班", overtimeRow.getProcessTypeName());
        assertTrue(overtimeRow.getAvailableForInitiation());
        assertNull(overtimeRow.getAvailabilityMessage());

        ProcessTemplate legacyRow = row(page, 1L);
        assertEquals("请假", legacyRow.getProcessTypeName());
        assertFalse(legacyRow.getAvailableForInitiation());
        assertEquals("暂不可发起，需核实原审批内容", legacyRow.getAvailabilityMessage());

        ProcessTemplate unpublishedRow = row(page, 3L);
        assertFalse(unpublishedRow.getAvailableForInitiation());
        assertNull(unpublishedRow.getAvailabilityMessage());

        List<ProcessType> groups = approvalTemplate.findStartable();
        assertEquals(2, groups.size());
        ProcessType leaveGroup = groups.stream().filter(g -> "请假".equals(g.getName())).findFirst().orElseThrow();
        ProcessType overtimeGroup = groups.stream().filter(g -> "加班".equals(g.getName())).findFirst().orElseThrow();
        List<Long> leaveIds = leaveGroup.getProcessTemplateList().stream().map(ProcessTemplate::getId).toList();
        assertTrue(leaveIds.contains(publishedLeave.getId()));
        assertFalse(leaveIds.contains(1L));
        assertFalse(leaveIds.contains(2L));
        assertFalse(leaveIds.contains(3L));
        assertEquals(List.of(publishedOvertime.getId()),
                overtimeGroup.getProcessTemplateList().stream().map(ProcessTemplate::getId).toList());
        assertTrue(leaveGroup.getProcessTemplateList().stream().allMatch(ProcessTemplate::getAvailableForInitiation));
        assertTrue(overtimeGroup.getProcessTemplateList().stream().allMatch(ProcessTemplate::getAvailableForInitiation));
    }

    /**
     * #461 review（ADR 0003/0046）：发布记录缺部署绑定时与 startable() 同口径——列表与
     * 可发起清单都标不可发起；发起仍按 201 拒绝。列表判定不得因此退化成逐模板读 zip/算摘要。
     */
    @Test
    public void publishedWithoutDeploymentBindingIsUnavailableInListAndStartableButStillRejectedOnStart() {
        ProcessTemplate published = save病假申请();
        approvalTemplate.publish(published.getId(), approvalTemplate.read(published.getId()).getRevision());
        jdbcTemplate.update("UPDATE oa_process_template_publication SET deployment_id = NULL "
                + "WHERE process_template_id = ?", published.getId());

        ProcessTemplate listed = row(approvalTemplate.findPage(new Page<>(1, 50)), published.getId());
        assertFalse(listed.getAvailableForInitiation(), "缺部署绑定的已发布模板不得在列表里显示可发起");
        assertEquals("暂不可发起，需核实原审批内容", listed.getAvailabilityMessage());

        assertTrue(approvalTemplate.findStartable().stream()
                        .flatMap(group -> group.getProcessTemplateList().stream())
                        .noneMatch(candidate -> published.getId().equals(candidate.getId())),
                "缺部署绑定的已发布模板不得出现在可发起清单");

        BusinessException failure = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForInitiation(published.getId()));
        assertEquals(201, failure.getCode());
        assertEquals("暂不可发起，需核实原审批内容", failure.getMessage());
    }

    private static ProcessTemplate row(IPage<ProcessTemplate> page, Long id) {
        return page.getRecords().stream()
                .filter(item -> id.equals(item.getId()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    public void unpublishedCanBeSavedAgainAndDeleted() {
        ProcessTemplate saved = save病假申请();
        saved.setName("病假申请改");
        approvalTemplate.saveUnpublished(saved);

        assertEquals("病假申请改", approvalTemplate.read(saved.getId()).getName());
        assertTrue(approvalTemplate.canWrite(saved.getId()));

        approvalTemplate.removeUnpublished(saved.getId());
        assertNull(approvalTemplate.read(saved.getId()));
        assertFalse(approvalTemplate.canWrite(saved.getId()));
    }

    @Test
    public void publishMakes未发布已发布AndReadOnly() {
        ProcessTemplate saved = save病假申请();

        approvalTemplate.publish(saved.getId(), approvalTemplate.read(saved.getId()).getRevision());

        assertFalse(approvalTemplate.canWrite(saved.getId()));
        assertEquals("病假申请", approvalTemplate.read(saved.getId()).getName());
    }

    @Test
    public void publishMakes未发布已发布AndStartable() {
        ProcessTemplate saved = save病假申请();
        approvalTemplate.publish(saved.getId(), approvalTemplate.read(saved.getId()).getRevision());

        SysUser alice = user(2L, "alice", "小艾");
        ProcessFormVo form = publishedLeaveForm();
        form.setProcessTemplateId(saved.getId());
        approval.startUp(alice, form);

        assertEquals(1, approvalListReader.started(new Page<>(1, 10), alice).getRecords().size());
        assertEquals(审批中, approvalListReader.started(new Page<>(1, 10), alice).getRecords().get(0).getStatus());
        assertFalse(approvalTemplate.canWrite(saved.getId()));
    }

    @Test
    public void demoApprovalArtifactPublishesAndStartsTheDemoFlow() throws Exception {
        ApprovalTemplate.UploadedProcessDefinition uploaded = approvalTemplate.uploadProcessDefinition(
                new MockMultipartFile("file", DemoApprovalArtifact.ARCHIVE_NAME, "application/zip",
                        DemoApprovalArtifact.zip()));
        assertEquals("demoApproval", uploaded.processDefinitionKey());

        ProcessTemplate template = new ProcessTemplate();
        template.setName("演示请假申请");
        template.setProcessTypeId(1L);
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());

        SysUser alice = user(2L, "alice", "小艾");
        ProcessFormVo form = publishedLeaveForm();
        form.setProcessTemplateId(template.getId());
        approval.startUp(alice, form);

        Task task = taskService.createTaskQuery().taskAssignee("bob").singleResult();
        assertNotNull(task);
        assertEquals("鲍勃审批", task.getName());
    }

    @Test
    public void uploadedFlowZipIsStoredOutsideClasspathAndCanBePublishedFromThatDirectory() throws Exception {
        Path processDirectory = Path.of("target/test-process-definitions").toAbsolutePath();
        Path classpathWriteTarget = Path.of("target/classes/processes/uploadedApproval.zip").toAbsolutePath();
        Files.deleteIfExists(classpathWriteTarget);
        byte[] zip = processDefinitionZip("uploadedApproval", "上传审批");
        MockMultipartFile upload = new MockMultipartFile(
                "file", "../../uploadedApproval.zip", "application/zip", zip);

        // The controller is gated; call it as the seeded configuration admin.
        LoginUserInfoHelper.setUserId(1L);
        LoginUserInfoHelper.setUsername("admin");
        Result result;
        try {
            result = processTemplateController.uploadProcessDefinition(upload);
        } finally {
            LoginUserInfoHelper.removeUserId();
            LoginUserInfoHelper.removeUsername();
        }

        assertEquals(200, result.getCode());
        assertFalse(Files.exists(classpathWriteTarget));
        @SuppressWarnings("unchecked")
        var uploadData = (Map<String, Object>) result.getData();
        String relativePath = (String) uploadData.get("processDefinitionPath");
        assertTrue(relativePath.startsWith("processes/sha256/"));
        assertTrue(relativePath.endsWith(".zip"));
        assertArrayEquals(zip, Files.readAllBytes(processDirectory.resolve(relativePath)));
        ProcessDefinitionStorage recreatedStorage = new ProcessDefinitionStorage(processDirectory);
        try (InputStream storedAfterRestart = recreatedStorage.open(relativePath)) {
            assertNotNull(storedAfterRestart);
            assertArrayEquals(zip, storedAfterRestart.readAllBytes());
        }

        ProcessTemplate template = 病假申请();
        template.setProcessDefinitionKey("uploadedApproval");
        template.setProcessDefinitionPath(relativePath);
        approvalTemplate.saveUnpublished(template);
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());

        assertEquals(ProcessDefinitionStorage.sha256(processDirectory.resolve(relativePath)),
                jdbcTemplate.queryForObject(
                        "SELECT artifact_sha256 FROM oa_process_template_publication WHERE process_template_id = ?",
                        String.class, template.getId()));
        clearEngineDefinitions("uploadedApproval");
        assertEquals(0L, repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey("uploadedApproval")
                .count());
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id IN (1, 2)");
        assertEquals(1, approvalTemplate.restorePublished());
        assertTrue(repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey("uploadedApproval")
                .count() > 0);
    }

    @Test
    public void processDefinitionPathCannotEscapeConfiguredDirectory() {
        ProcessDefinitionStorage storage = new ProcessDefinitionStorage(
                Path.of("target/test-process-definitions"));

        assertThrows(IllegalArgumentException.class, () -> storage.resolve("../outside.zip"));
    }

    @Test
    public void uploadingSameFilenameWithDifferentContentKeepsBothContentAddressedArtifacts() throws Exception {
        Path directory = Path.of("target/test-content-addressed-definitions");
        ProcessDefinitionStorage storage = new ProcessDefinitionStorage(directory);
        byte[] firstBytes = processDefinitionZip("sameName");
        byte[] secondBytes = processDefinitionZip("differentContent");

        var first = storage.store(new MockMultipartFile("file", "sameName.zip", "application/zip", firstBytes));
        var same = storage.store(new MockMultipartFile("file", "sameName.zip", "application/zip", firstBytes));
        var second = storage.store(new MockMultipartFile("file", "sameName.zip", "application/zip", secondBytes));

        assertEquals(first.processDefinitionPath(), same.processDefinitionPath());
        assertNotEquals(first.processDefinitionPath(), second.processDefinitionPath());
        assertArrayEquals(firstBytes, Files.readAllBytes(directory.resolve(first.processDefinitionPath())));
        assertArrayEquals(secondBytes, Files.readAllBytes(directory.resolve(second.processDefinitionPath())));
        assertTrue(storage.matchesSha256(first.processDefinitionPath(), first.sha256()));
    }

    @Test
    public void contentAddressCollisionNeverReplacesExistingBytes() throws Exception {
        Path directory = Path.of("target/test-content-address-collision");
        ProcessDefinitionStorage storage = new ProcessDefinitionStorage(directory);
        Files.createDirectories(directory);
        byte[] requested = processDefinitionZip("collisionKey");
        Path tempArchive = Files.createTempFile(directory, "digest-", ".zip");
        String digest;
        try {
            Files.write(tempArchive, requested);
            digest = ProcessDefinitionStorage.sha256(tempArchive);
        } finally {
            Files.deleteIfExists(tempArchive);
        }
        Path destination = directory.resolve("processes/sha256/" + digest + ".zip");
        Files.createDirectories(destination.getParent());
        byte[] existing = {1, 2, 3};
        Files.write(destination, existing);

        assertThrows(IOException.class, () -> storage.store(
                new MockMultipartFile("file", "collisionKey.zip", "application/zip", requested)));

        assertArrayEquals(existing, Files.readAllBytes(destination));
    }

    @Test
    public void fallsBackToNonReplacingMoveWhenHardLinksAreUnavailable() throws Exception {
        Path directory = Path.of("target/test-hard-link-fallback");
        ProcessDefinitionStorage storage = new ProcessDefinitionStorage(directory, (link, existing) -> {
            throw new FileSystemException(existing.toString(), link.toString(), "Operation not supported");
        });
        byte[] requested = processDefinitionZip("fallbackKey");

        var uploaded = storage.store(new MockMultipartFile(
                "file", "fallbackKey.zip", "application/zip", requested));

        assertArrayEquals(requested, Files.readAllBytes(directory.resolve(uploaded.processDefinitionPath())));
        assertTrue(storage.matchesSha256(uploaded.processDefinitionPath(), uploaded.sha256()));
    }

    @Test
    public void sameBpmnKeyUsesEachTemplatesPinnedDefinitionWhenStartingApproval() throws Exception {
        String key = "sameKeyFrozenContract";
        ProcessTemplate first = saveUploadedTemplate("版本一", key, processDefinitionZip(key, "版本一审批"));
        approvalTemplate.publish(first.getId(), approvalTemplate.read(first.getId()).getRevision());
        ApprovalTemplate.PublishedApproval firstPublication = approvalTemplate.resolveForInitiation(first.getId());

        ProcessTemplate second = saveUploadedTemplate("版本二", key, processDefinitionZip(key, "版本二审批"));
        approvalTemplate.publish(second.getId(), approvalTemplate.read(second.getId()).getRevision());
        ApprovalTemplate.PublishedApproval secondPublication = approvalTemplate.resolveForInitiation(second.getId());
        assertNotEquals(firstPublication.processDefinitionId(), secondPublication.processDefinitionId());

        SysUser alice = user(2L, "alice", "小艾");
        ProcessFormVo firstForm = publishedLeaveForm();
        firstForm.setProcessTemplateId(first.getId());
        approval.startUp(alice, firstForm);
        ProcessInstance firstInstance = runtimeService.createProcessInstanceQuery()
                .processInstanceBusinessKey(findStartedBusinessKey(alice, first.getId()))
                .singleResult();

        assertEquals(firstPublication.processDefinitionId(), firstInstance.getProcessDefinitionId());
        Task firstTask = taskService.createTaskQuery().processInstanceId(firstInstance.getId()).singleResult();
        assertEquals("版本一审批", firstTask.getName());

        ProcessFormVo secondForm = publishedLeaveForm();
        secondForm.setProcessTemplateId(second.getId());
        approval.startUp(alice, secondForm);
        ProcessInstance secondInstance = runtimeService.createProcessInstanceQuery()
                .processInstanceBusinessKey(findStartedBusinessKey(alice, second.getId()))
                .singleResult();
        assertEquals(secondPublication.processDefinitionId(), secondInstance.getProcessDefinitionId());
        assertEquals("版本二审批", taskService.createTaskQuery()
                .processInstanceId(secondInstance.getId()).singleResult().getName());
    }

    @Test
    public void publicationWriteFailureAfterDeploymentRollsBackDefinitionBindingAndStatus() throws Exception {
        String key = "publishRollbackContract";
        ProcessTemplate template = saveUploadedTemplate(key, key, processDefinitionZip(key, "回滚审批"));
        jdbcTemplate.execute("ALTER TABLE oa_process_template_publication ADD CONSTRAINT fail_publication_sha "
                + "CHECK (artifact_sha256 = '0000000000000000000000000000000000000000000000000000000000000000')");
        try {
            assertThrows(RuntimeException.class, () -> approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision()));
        } finally {
            jdbcTemplate.execute("ALTER TABLE oa_process_template_publication DROP CONSTRAINT IF EXISTS fail_publication_sha");
        }

        assertEquals(0, repositoryService.createProcessDefinitionQuery().processDefinitionKey(key).count());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_template_publication WHERE process_template_id = ?",
                Integer.class, template.getId()));
        assertEquals(0, approvalTemplate.read(template.getId()).getStatus());
        assertTrue(approvalTemplate.canWrite(template.getId()));
    }

    @Test
    public void restoringPublishedTemplatesIsAtomicRetryableAndIdempotent() throws Exception {
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id IN (1, 2)");
        String firstKey = "restoreFirstContract";
        String secondKey = "restoreSecondContract";
        byte[] firstZip = processDefinitionZip(firstKey, "第一项审批");
        byte[] secondZip = processDefinitionZip(secondKey, "第二项审批");
        ProcessTemplate first = saveUploadedTemplate(firstKey, firstKey, firstZip);
        ProcessTemplate second = saveUploadedTemplate(secondKey, secondKey, secondZip);
        approvalTemplate.publish(first.getId(), approvalTemplate.read(first.getId()).getRevision());
        approvalTemplate.publish(second.getId(), approvalTemplate.read(second.getId()).getRevision());
        String firstOldDefinitionId = publicationDefinitionId(first.getId());
        String secondOldDefinitionId = publicationDefinitionId(second.getId());
        clearEngineDefinitions(firstKey);
        clearEngineDefinitions(secondKey);

        Path secondArchive = Path.of("target/test-process-definitions")
                .resolve(approvalTemplate.read(second.getId()).getProcessDefinitionPath()).toAbsolutePath();
        Files.write(secondArchive, new byte[]{1, 2, 3, 4});
        assertThrows(RuntimeException.class, () -> approvalTemplate.restorePublished());

        assertEquals(0, repositoryService.createProcessDefinitionQuery().processDefinitionKey(firstKey).count());
        assertEquals(0, repositoryService.createProcessDefinitionQuery().processDefinitionKey(secondKey).count());
        assertEquals(1, approvalTemplate.read(first.getId()).getStatus());
        assertEquals(1, approvalTemplate.read(second.getId()).getStatus());
        assertEquals(firstOldDefinitionId, publicationDefinitionId(first.getId()));
        assertEquals(secondOldDefinitionId, publicationDefinitionId(second.getId()));

        Files.write(secondArchive, secondZip);
        assertEquals(2, approvalTemplate.restorePublished());
        assertNotEquals(firstOldDefinitionId, approvalTemplate.resolveForInitiation(first.getId()).processDefinitionId());
        assertNotEquals(secondOldDefinitionId, approvalTemplate.resolveForInitiation(second.getId()).processDefinitionId());
        long definitionCount = repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(firstKey).count()
                + repositoryService.createProcessDefinitionQuery().processDefinitionKey(secondKey).count();
        assertEquals(0, approvalTemplate.restorePublished());
        assertEquals(definitionCount, repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(firstKey).count()
                + repositoryService.createProcessDefinitionQuery().processDefinitionKey(secondKey).count());
    }

    @Test
    public void restoresManuallyVerifiedArtifactWithoutInventingOldEngineIds() throws Exception {
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id IN (1, 2)");
        String key = "manualRepairContract";
        ProcessTemplate template = saveUploadedTemplate(key, key, processDefinitionZip(key, "人工核实审批"));
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        String path = jdbcTemplate.queryForObject(
                "SELECT artifact_path FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, template.getId());
        String sha256 = jdbcTemplate.queryForObject(
                "SELECT artifact_sha256 FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, template.getId());
        clearEngineDefinitions(key);
        jdbcTemplate.update("UPDATE oa_process_template_publication SET deployment_id = NULL, process_definition_id = NULL "
                + "WHERE process_template_id = ?", template.getId());

        assertEquals(1, approvalTemplate.restorePublished());
        assertNotNull(approvalTemplate.resolveForInitiation(template.getId()).processDefinitionId());
        assertEquals(path, jdbcTemplate.queryForObject(
                "SELECT artifact_path FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, template.getId()));
        assertEquals(sha256, jdbcTemplate.queryForObject(
                "SELECT artifact_sha256 FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, template.getId()));
    }

    @Test
    public void replacedPublishedArtifactIsRejectedBeforeApprovalSideEffects() throws Exception {
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id IN (1, 2)");
        String key = "tamperedStartContract";
        ProcessTemplate template = saveUploadedTemplate(key, key, processDefinitionZip(key, "原始审批"));
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        Path archive = Path.of("target/test-process-definitions")
                .resolve(template.getProcessDefinitionPath()).toAbsolutePath();
        Files.write(archive, processDefinitionZip(key, "被替换的审批"));
        SysUser alice = user(2L, "alice", "小艾");
        ProcessFormVo form = publishedLeaveForm();
        form.setProcessTemplateId(template.getId());
        form.setAttachmentDraftId("9d4ee9ae-a60f-4b07-859d-f9d43d98d261");
        form.setCcUserIds(List.of(5L));

        assertThrows(RuntimeException.class, () -> approval.startUp(alice, form));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process_cc", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_attachment WHERE process_id IS NOT NULL", Integer.class));
        assertEquals(0, runtimeService.createProcessInstanceQuery().count());
    }

    @Test
    public void configuredStartupRecoveryRunnerPropagatesMissingLegacyEvidence() {
        assertThrows(RuntimeException.class,
                () -> new PublishedTemplateRedeployRunner(processService, approvalTemplate)
                        .run(new org.springframework.boot.DefaultApplicationArguments()));
        assertEquals(1, approvalTemplate.read(1L).getStatus());
    }

    @Test
    public void publishRacesWithSaveDeleteAndDuplicatePublishWithoutBreakingFreeze() throws Exception {
        assertCompetingOperationWaitsForPublication("raceSaveContract", "save");
        assertCompetingOperationWaitsForPublication("raceDeleteContract", "delete");
        assertCompetingOperationWaitsForPublication("racePublishContract", "publish");
    }

    @Test
    public void publishFailsWhen流程zipDoesNotMakeStartableKeeps未发布() {
        clearEngineDefinitions("qingjia");
        ProcessTemplate template = 病假申请();
        template.setProcessDefinitionKey("cannotStartFromQingjia");
        template.setProcessDefinitionPath("processes/qingjia.zip");
        approvalTemplate.saveUnpublished(template);

        assertThrows(RuntimeException.class, () -> approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision()));

        assertTrue(approvalTemplate.canWrite(template.getId()));
        SysUser alice = user(2L, "alice", "小艾");
        ProcessFormVo unpublishedForm = publishedLeaveForm();
        unpublishedForm.setProcessTemplateId(template.getId());
        assertThrows(RuntimeException.class, () -> approval.startUp(alice, unpublishedForm));
        ProcessFormVo alreadyPublishedQingjia = publishedLeaveForm();
        alreadyPublishedQingjia.setProcessTemplateId(2L);
        assertThrows(RuntimeException.class, () -> approval.startUp(alice, alreadyPublishedQingjia));
        assertTrue(approvalListReader.started(new Page<>(1, 10), alice).getRecords().isEmpty());
    }

    @Test
    public void publishFailsWhen流程zipMissingKeeps未发布() {
        ProcessTemplate template = 病假申请();
        template.setProcessDefinitionPath("processes/missing-no-such.zip");
        approvalTemplate.saveUnpublished(template);

        assertThrows(RuntimeException.class, () -> approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision()));

        assertTrue(approvalTemplate.canWrite(template.getId()));
        assertEquals("病假申请", approvalTemplate.read(template.getId()).getName());
    }

    @Test
    public void publishFailsWhen流程zipPathEmptyKeeps未发布() {
        ProcessTemplate template = 病假申请();
        template.setProcessDefinitionPath(null);
        approvalTemplate.saveUnpublished(template);

        assertThrows(RuntimeException.class, () -> approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision()));

        assertTrue(approvalTemplate.canWrite(template.getId()));
    }

    @Test
    public void publishFailsWhen流程zipHasNoKeyKeeps未发布() {
        ProcessTemplate template = 病假申请();
        template.setProcessDefinitionKey(null);
        approvalTemplate.saveUnpublished(template);

        assertThrows(RuntimeException.class, () -> approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision()));

        assertTrue(approvalTemplate.canWrite(template.getId()));
    }

    @Test
    public void 已发布CannotSaveDeleteOrRepublishButCanBeRead() {
        assertEquals("请假申请", approvalTemplate.read(1L).getName());
        assertEquals("暂不可发起，需核实原审批内容", approvalTemplate.read(1L).getAvailabilityMessage());
        assertFalse(approvalTemplate.canWrite(1L));

        ProcessTemplate change = new ProcessTemplate();
        change.setId(1L);
        change.setName("改掉请假申请");
        change.setProcessTypeId(1L);
        assertThrows(RuntimeException.class, () -> approvalTemplate.saveUnpublished(change));
        assertEquals("请假申请", approvalTemplate.read(1L).getName());

        assertThrows(RuntimeException.class, () -> approvalTemplate.removeUnpublished(1L));
        assertEquals("请假申请", approvalTemplate.read(1L).getName());

        assertThrows(RuntimeException.class, () -> approvalTemplate.publish(1L, approvalTemplate.read(1L).getRevision()));
        assertFalse(approvalTemplate.canWrite(1L));
    }

    @Test
    public void legacyRecordsBecomeIndependentTemplatesAndDetailSeparatesTemplateFromVersions() {
        ProcessTemplate first = approvalTemplate.read(1L);
        ProcessTemplate second = approvalTemplate.read(2L);

        assertEquals("请假申请", first.getName());
        assertEquals("请假申请", second.getName());
        assertNotNull(first.getTemplateId());
        assertNotNull(second.getTemplateId());
        assertNotEquals(first.getTemplateId(), second.getTemplateId(), "同名旧记录不得合并进同一个模板");
        assertEquals(1, first.getVersionNo());
        assertEquals(1, second.getVersionNo());
        assertEquals("UPLOAD", first.getProcessSource());
        assertEquals("UPLOAD", second.getProcessSource());
        assertEquals(1, first.getVersions().size());
        assertEquals(1L, first.getVersions().get(0).getId());
        assertTrue(Boolean.TRUE.equals(first.getCurrentVersion()));

        ProcessTemplateDetailVo detail = approvalTemplate.readTemplate(first.getTemplateId());
        assertNotNull(detail);
        assertEquals(first.getTemplateId(), detail.getId());
        assertEquals("请假申请", detail.getName());
        assertEquals("GENERAL", detail.getPurpose());
        assertTrue(Boolean.TRUE.equals(detail.getEnabled()));
        assertEquals(1L, detail.getCurrentVersionId());
        assertNull(detail.getUnpublishedVersionId());
        assertEquals(1, detail.getVersions().size());
        assertEquals(1, detail.getVersions().get(0).getVersionNo());
        assertTrue(Boolean.TRUE.equals(detail.getVersions().get(0).getCurrentVersion()));

        ProcessTemplateDetailVo unpublishedDetail = approvalTemplate.readTemplate(3L);
        assertEquals(3L, unpublishedDetail.getUnpublishedVersionId());
        assertNull(unpublishedDetail.getCurrentVersionId());
        assertEquals(1, unpublishedDetail.getVersions().size());
    }

    @Test
    public void templateDetailKeepsOneCurrentAndAtMostOneUnpublishedVersion() throws Exception {
        String key = "versionDetailContract";
        ProcessTemplate template = saveUploadedTemplate(
                "版本详情模板", key, processDefinitionZip(key, "版本一审批"));
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        Long templateId = template.getTemplateId();
        assertNotNull(templateId);

        ProcessTemplate published = approvalTemplate.read(template.getId());
        assertEquals(templateId, published.getTemplateId());
        assertEquals(1, published.getVersionNo());
        assertEquals("UPLOAD", published.getProcessSource());
        assertEquals("GENERAL", published.getTemplatePurpose());
        assertTrue(Boolean.TRUE.equals(published.getTemplateEnabled()));
        assertEquals(template.getId(), published.getTemplateCurrentVersionId());
        assertTrue(Boolean.TRUE.equals(published.getCurrentVersion()));
        assertEquals(1, published.getVersions().size());

        jdbcTemplate.update("INSERT INTO oa_process_template "
                + "(template_id, version_no, name, process_type_id, process_definition_key, "
                + "process_source, design_definition, status, is_deleted) "
                + "VALUES (?, 2, '版本详情模板', 1, ?, 'VISUAL', '{\"nodes\":[]}', 0, 0)",
                templateId, key);
        Long unpublishedId = jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process_template WHERE template_id = ? AND version_no = 2",
                Long.class, templateId);

        ProcessTemplate refreshed = approvalTemplate.read(template.getId());
        assertEquals(2, refreshed.getVersions().size());
        assertEquals(List.of(1, 2), refreshed.getVersions().stream()
                .map(ProcessTemplate::getVersionNo).toList());
        assertEquals("VISUAL", refreshed.getVersions().get(1).getProcessSource());
        assertEquals("{\"nodes\":[]}", refreshed.getVersions().get(1).getDesignDefinition());
        assertTrue(Boolean.TRUE.equals(refreshed.getCurrentVersion()));

        ProcessTemplateDetailVo detail = approvalTemplate.readTemplate(templateId);
        assertEquals(template.getId(), detail.getCurrentVersionId());
        assertEquals(unpublishedId, detail.getUnpublishedVersionId());
        assertEquals(2, detail.getVersions().size());
        assertTrue(Boolean.TRUE.equals(detail.getVersions().get(0).getCurrentVersion()));
        assertFalse(Boolean.TRUE.equals(detail.getVersions().get(1).getCurrentVersion()));

        assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                "INSERT INTO oa_process_template "
                        + "(template_id, version_no, name, process_type_id, process_definition_key, "
                        + "process_source, status, is_deleted) "
                        + "VALUES (?, 3, '版本详情模板', 1, ?, 'VISUAL', 0, 0)",
                templateId, key), "同一模板最多一个未发布版本");

        jdbcTemplate.update("UPDATE oa_process_template_def SET enabled = 0 WHERE id = ?", templateId);
        ProcessTemplateDetailVo disabled = approvalTemplate.readTemplate(templateId);
        assertFalse(Boolean.TRUE.equals(disabled.getEnabled()));
        ProcessTemplate disabledVersion = approvalTemplate.read(template.getId());
        assertFalse(Boolean.TRUE.equals(disabledVersion.getAvailableForInitiation()));
        assertEquals("审批模板已停用，暂不可发起", disabledVersion.getAvailabilityMessage());
    }

    @Test
    public void unknownPurposeRequiresReviewAndBlocksGenericInitiation() throws Exception {
        String key = "unknownPurposeContract";
        ProcessTemplate template = saveUploadedTemplate(
                "用途待核实模板", key, processDefinitionZip(key, "用途审批"));
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        Long templateId = template.getTemplateId();
        jdbcTemplate.update("UPDATE oa_process_template_def SET purpose = 'UNKNOWN' WHERE id = ?", templateId);

        ProcessTemplate version = approvalTemplate.read(template.getId());
        assertTrue(Boolean.TRUE.equals(version.getPurposeReviewRequired()));
        assertNotNull(version.getPurposeReviewMessage());
        assertTrue(version.getPurposeReviewMessage().contains("核实"));
        assertFalse(Boolean.TRUE.equals(version.getAvailableForInitiation()));
        assertTrue(version.getAvailabilityMessage().contains("核实"));
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .noneMatch(candidate -> template.getId().equals(candidate.getId())));

        ProcessTemplateDetailVo detail = approvalTemplate.readTemplate(templateId);
        assertTrue(Boolean.TRUE.equals(detail.getPurposeReviewRequired()));
        assertNotNull(detail.getPurposeReviewMessage());
        assertEquals("UNKNOWN", detail.getPurpose());

        SysUser alice = user(2L, "alice", "小艾");
        ProcessFormVo form = publishedLeaveForm();
        form.setProcessTemplateId(template.getId());
        BusinessException rejected = assertThrows(BusinessException.class, () -> approval.startUp(alice, form));
        assertEquals(201, rejected.getCode());
        assertTrue(rejected.getMessage().contains("核实"));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process", Integer.class));

        jdbcTemplate.update("UPDATE oa_process_template_def SET purpose = 'BUSINESS' WHERE id = ?", templateId);
        BusinessException businessRejected = assertThrows(BusinessException.class,
                () -> approval.startUp(alice, form));
        assertEquals(201, businessRejected.getCode());
        assertEquals("业务单据请从业务页发起", businessRejected.getMessage());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process", Integer.class));
    }

    @Test
    public void purposeSelectedOnCreateChangesWhileUnpublishedAndLocksAfterFirstPublish() throws Exception {
        String key = "purposeLockContract";
        ProcessTemplate template = new ProcessTemplate();
        template.setName("用途锁定模板");
        template.setProcessTypeId(1L);
        template.setTemplatePurpose(ApprovalTemplateSupport.用途_业务);
        template.setTemplateBusinessType("expense.claim");
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", key + ".zip", "application/zip", processDefinitionZip(key, "用途审批")));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        Long templateId = template.getTemplateId();
        ProcessTemplateDetailVo detail = approvalTemplate.readTemplate(templateId);
        assertEquals("BUSINESS", detail.getPurpose());
        assertEquals("expense.claim", detail.getBusinessType());
        assertFalse(Boolean.TRUE.equals(detail.getPurposeLocked()));

        // 未发布期间可改用途；流程来源与用途分开管理，仍是流程 zip。
        ProcessTemplateDetailVo changed = processTemplateService.updatePurpose(templateId, "GENERAL", null);
        assertEquals("GENERAL", changed.getPurpose());
        assertNull(changed.getBusinessType());
        assertEquals("UPLOAD", approvalTemplate.read(template.getId()).getProcessSource());

        processTemplateService.updatePurpose(templateId, "BUSINESS", "expense.claim");
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        ProcessTemplateDetailVo published = approvalTemplate.readTemplate(templateId);
        assertEquals("BUSINESS", published.getPurpose());
        assertTrue(Boolean.TRUE.equals(published.getPurposeLocked()));
        BusinessException locked = assertThrows(BusinessException.class,
                () -> processTemplateService.updatePurpose(templateId, "GENERAL", null));
        assertEquals(201, locked.getCode());
        assertEquals("首次发布后模板用途固定，不能修改", locked.getMessage());
        assertEquals("BUSINESS", approvalTemplate.readTemplate(templateId).getPurpose());
    }

    @Test
    public void firstPublishSerializesWithConcurrentPurposeUpdateOnDefRowLock() throws Exception {
        ProcessTemplate template = saveUploadedBusinessUnpublished(
                "并发发布用途模板", "expense.claim", "publishPurposeLock");
        Long templateId = template.getTemplateId();
        CountDownLatch published = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch competitorStarted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        Future<?> publisher = executor.submit(() -> transaction.executeWithoutResult(status -> {
            approvalTemplate.publish(
                    template.getId(), approvalTemplate.read(template.getId()).getRevision());
            published.countDown();
            await(allowCommit);
        }));
        try {
            assertTrue(published.await(10, TimeUnit.SECONDS));
            Future<?> competitor = executor.submit(() -> {
                competitorStarted.countDown();
                processTemplateService.updatePurpose(templateId, "GENERAL", null);
            });
            assertTrue(competitorStarted.await(10, TimeUnit.SECONDS));
            String waiting = ConcurrencyContractSupport.awaitBlockedStatement(
                    jdbcTemplate, "oa_process_template_def", "并发用途更新");
            assertTrue(waiting.toUpperCase(Locale.ROOT).contains("FOR UPDATE"), waiting);
            allowCommit.countDown();
            publisher.get(10, TimeUnit.SECONDS);
            ExecutionException refused = assertThrows(ExecutionException.class,
                    () -> competitor.get(10, TimeUnit.SECONDS));
            assertTrue(refused.getCause() instanceof BusinessException, String.valueOf(refused.getCause()));
            assertEquals("首次发布后模板用途固定，不能修改",
                    ((BusinessException) refused.getCause()).getMessage());
        } finally {
            allowCommit.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
        assertEquals("BUSINESS", approvalTemplate.readTemplate(templateId).getPurpose());
        assertEquals(template.getId(), jdbcTemplate.queryForObject(
                "SELECT current_version_id FROM oa_process_template_def WHERE id = ?",
                Long.class, templateId));
    }

    @Test
    public void publishWaitsForDefRowLockAndValidatesAgainstLatestPurpose() throws Exception {
        ProcessTemplate template = saveUploadedBusinessUnpublished(
                "先改用途后发布模板", "expense.claim", "publishPurposeRace");
        Long templateId = template.getTemplateId();
        CountDownLatch purposeUpdated = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch publisherStarted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        Future<?> updater = executor.submit(() -> transaction.executeWithoutResult(status -> {
            processTemplateService.updatePurpose(templateId, "GENERAL", null);
            purposeUpdated.countDown();
            await(allowCommit);
        }));
        try {
            assertTrue(purposeUpdated.await(10, TimeUnit.SECONDS));
            Future<?> publisher = executor.submit(() -> {
                publisherStarted.countDown();
                approvalTemplate.publish(
                        template.getId(), approvalTemplate.read(template.getId()).getRevision());
            });
            assertTrue(publisherStarted.await(10, TimeUnit.SECONDS));
            String waiting = ConcurrencyContractSupport.awaitBlockedStatement(
                    jdbcTemplate, "oa_process_template_def", "并发发布");
            assertTrue(waiting.toUpperCase(Locale.ROOT).contains("FOR UPDATE"), waiting);
            allowCommit.countDown();
            updater.get(10, TimeUnit.SECONDS);
            publisher.get(10, TimeUnit.SECONDS);
        } finally {
            allowCommit.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
        assertEquals("GENERAL", approvalTemplate.readTemplate(templateId).getPurpose());
        assertNull(approvalTemplate.readTemplate(templateId).getBusinessType());
        assertEquals(template.getId(), jdbcTemplate.queryForObject(
                "SELECT current_version_id FROM oa_process_template_def WHERE id = ?",
                Long.class, templateId));
        assertEquals(ApprovalTemplateSupport.已发布, approvalTemplate.read(template.getId()).getStatus());
    }

    private ProcessTemplate saveUploadedBusinessUnpublished(
            String name, String businessType, String key) throws IOException {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setProcessTypeId(1L);
        template.setTemplatePurpose(ApprovalTemplateSupport.用途_业务);
        template.setTemplateBusinessType(businessType);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", key + ".zip", "application/zip",
                processDefinitionZip(key, "并发用途审批")));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    @Test
    public void purposeCreationValidatesBusinessTypeAndRejectsUnknownChoice() {
        ProcessTemplate missingBusinessType = new ProcessTemplate();
        missingBusinessType.setName("缺业务类型");
        missingBusinessType.setProcessTypeId(1L);
        missingBusinessType.setTemplatePurpose(ApprovalTemplateSupport.用途_业务);
        BusinessException missing = assertThrows(BusinessException.class,
                () -> approvalTemplate.saveUnpublished(missingBusinessType));
        assertEquals(201, missing.getCode());
        assertEquals("业务单据审批必须指定业务类型", missing.getMessage());

        ProcessTemplate invalidChoice = new ProcessTemplate();
        invalidChoice.setName("非法用途");
        invalidChoice.setProcessTypeId(1L);
        invalidChoice.setTemplatePurpose(ApprovalTemplateSupport.用途_待核实);
        BusinessException invalid = assertThrows(BusinessException.class,
                () -> approvalTemplate.saveUnpublished(invalidChoice));
        assertEquals(201, invalid.getCode());
        assertEquals("模板用途无效，只能选择通用审批或业务单据审批", invalid.getMessage());

        ProcessTemplate generalWithBusiness = new ProcessTemplate();
        generalWithBusiness.setName("通用带业务类型");
        generalWithBusiness.setProcessTypeId(1L);
        generalWithBusiness.setTemplatePurpose(ApprovalTemplateSupport.用途_通用);
        generalWithBusiness.setTemplateBusinessType("expense.claim");
        BusinessException generalRejected = assertThrows(BusinessException.class,
                () -> approvalTemplate.saveUnpublished(generalWithBusiness));
        assertEquals(201, generalRejected.getCode());
        assertEquals("通用审批不能指定业务类型", generalRejected.getMessage());
    }

    @Test
    public void unknownLegacyTemplateNeedsExplicitConfirmationOnceAndStaysLocked() throws Exception {
        String key = "unknownConfirmContract";
        ProcessTemplate template = saveUploadedTemplate(
                "待核实旧模板", key, processDefinitionZip(key, "旧流程审批"));
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        Long templateId = template.getTemplateId();
        jdbcTemplate.update("UPDATE oa_process_template_def SET purpose = 'UNKNOWN', business_type = NULL "
                + "WHERE id = ?", templateId);

        ProcessTemplateDetailVo before = approvalTemplate.readTemplate(templateId);
        assertEquals("UNKNOWN", before.getPurpose());
        assertTrue(Boolean.TRUE.equals(before.getPurposeReviewRequired()));
        assertFalse(Boolean.TRUE.equals(before.getPurposeLocked()));
        assertFalse(Boolean.TRUE.equals(approvalTemplate.read(template.getId()).getAvailableForInitiation()));
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .noneMatch(candidate -> template.getId().equals(candidate.getId())));

        // 管理员显式确认用途后才进入通用发起，并在首次确认后锁定。
        ProcessTemplateDetailVo confirmed = processTemplateService.updatePurpose(templateId, "GENERAL", null);
        assertEquals("GENERAL", confirmed.getPurpose());
        assertFalse(Boolean.TRUE.equals(confirmed.getPurposeReviewRequired()));
        assertTrue(Boolean.TRUE.equals(confirmed.getPurposeLocked()));
        assertTrue(Boolean.TRUE.equals(approvalTemplate.read(template.getId()).getAvailableForInitiation()));
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .anyMatch(candidate -> template.getId().equals(candidate.getId())));

        BusinessException locked = assertThrows(BusinessException.class,
                () -> processTemplateService.updatePurpose(templateId, "BUSINESS", "expense.claim"));
        assertEquals(201, locked.getCode());
        assertEquals("首次发布后模板用途固定，不能修改", locked.getMessage());
    }

    @Test
    public void businessBindingSwitchIsAtomicOnlyBusinessTemplatesCanBindAndOldStaysBusiness() throws Exception {
        ProcessTemplate first = createBusinessTemplate("旧报销审批", "expense.claim", "bindingOld");
        ProcessTemplate second = createBusinessTemplate("新报销审批", "expense.claim", "bindingNew");
        ProcessTemplate general = saveUploadedTemplate("通用模板", "bindingGeneral",
                processDefinitionZip("bindingGeneral", "通用审批"));
        approvalTemplate.publish(general.getId(), approvalTemplate.read(general.getId()).getRevision());
        ProcessTemplate unpublishedBusiness = saveBusinessUnpublished("未发布业务模板", "expense.claim");
        ProcessTemplate otherBusiness = createBusinessTemplate("请假业务模板", "attendance.leave", "bindingLeave");

        BusinessTemplateBindingVo bound = processTemplateService.bindBusinessTemplate(
                "expense.claim", first.getTemplateId());
        assertEquals("expense.claim", bound.getBusinessType());
        assertEquals(first.getTemplateId(), bound.getTemplateId());
        assertEquals(first.getTemplateId(), bindingTemplateId("expense.claim"));

        // 换绑：新模板生效；旧业务模板用途仍是 BUSINESS，且两个业务模板都不进入通用发起清单。
        processTemplateService.bindBusinessTemplate("expense.claim", second.getTemplateId());
        assertEquals(second.getTemplateId(), bindingTemplateId("expense.claim"));
        assertEquals("BUSINESS", approvalTemplate.readTemplate(first.getTemplateId()).getPurpose());
        assertTrue(approvalTemplate.findStartable().stream()
                .flatMap(group -> group.getProcessTemplateList().stream())
                .noneMatch(candidate -> first.getId().equals(candidate.getId())
                        || second.getId().equals(candidate.getId())));

        BusinessException generalReject = assertThrows(BusinessException.class,
                () -> processTemplateService.bindBusinessTemplate("expense.claim", general.getTemplateId()));
        assertEquals(201, generalReject.getCode());
        assertEquals("只能绑定业务单据用途的审批模板", generalReject.getMessage());

        BusinessException unpublishedReject = assertThrows(BusinessException.class,
                () -> processTemplateService.bindBusinessTemplate(
                        "expense.claim", unpublishedBusiness.getTemplateId()));
        assertEquals(201, unpublishedReject.getCode());
        assertEquals("业务模板尚未发布生效，不能绑定", unpublishedReject.getMessage());

        BusinessException mismatchReject = assertThrows(BusinessException.class,
                () -> processTemplateService.bindBusinessTemplate("expense.claim", otherBusiness.getTemplateId()));
        assertEquals(201, mismatchReject.getCode());
        assertEquals("业务类型与模板用途不匹配", mismatchReject.getMessage());

        // 非法绑定失败不改变原绑定。
        assertEquals(second.getTemplateId(), bindingTemplateId("expense.claim"));
        assertTrue(processTemplateService.listBusinessBindings().stream()
                .anyMatch(binding -> "expense.claim".equals(binding.getBusinessType())
                        && second.getTemplateId().equals(binding.getTemplateId())));
        assertTrue(processTemplateService.listBusinessTypes().contains("expense.claim"));
    }

    @Test
    public void businessInitiationRejectsDisabledMismatchAndBrokenEvidenceWithoutWriting() throws Exception {
        ProcessTemplate business = createBusinessTemplate("业务资格模板", "expense.claim", "businessGate");
        ApprovalTemplate.PublishedApproval approved = approvalTemplate.resolveForBusinessInitiation(
                "expense.claim", business.getTemplateId());
        assertEquals(business.getId(), approved.template().getId());

        BusinessException mismatch = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForBusinessInitiation("hr.transfer", business.getTemplateId()));
        assertEquals(201, mismatch.getCode());
        assertEquals("业务模板与业务类型不匹配，不能发起", mismatch.getMessage());

        jdbcTemplate.update("UPDATE oa_process_template_def SET enabled = 0 WHERE id = ?",
                business.getTemplateId());
        BusinessException disabled = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForBusinessInitiation(
                        "expense.claim", business.getTemplateId()));
        assertEquals(201, disabled.getCode());
        assertEquals("审批模板已停用，暂不可发起", disabled.getMessage());
        jdbcTemplate.update("UPDATE oa_process_template_def SET enabled = 1 WHERE id = ?",
                business.getTemplateId());

        jdbcTemplate.update("UPDATE oa_process_template_publication SET artifact_sha256 = ? "
                + "WHERE process_template_id = ?", "0".repeat(64), business.getId());
        BusinessException broken = assertThrows(BusinessException.class,
                () -> approvalTemplate.resolveForBusinessInitiation(
                        "expense.claim", business.getTemplateId()));
        assertEquals(201, broken.getCode());
        assertEquals("暂不可发起，需核实原审批内容", broken.getMessage());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process WHERE business_type = 'expense.claim'", Integer.class));
    }

    @Test
    public void restartKeepsFrozenArtifactAndLegacyInFlightApprovalProcessable() throws Exception {
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id IN (1, 2)");
        String key = "legacyRestartContract";
        ProcessTemplate template = saveUploadedTemplate(
                "旧流程重启模板", key, processDefinitionZip(key, "旧流程审批"));
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        String artifactPath = jdbcTemplate.queryForObject(
                "SELECT artifact_path FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, template.getId());
        String artifactSha = jdbcTemplate.queryForObject(
                "SELECT artifact_sha256 FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, template.getId());
        String definitionId = publicationDefinitionId(template.getId());
        String deploymentId = jdbcTemplate.queryForObject(
                "SELECT deployment_id FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, template.getId());

        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        ProcessFormVo form = publishedLeaveForm();
        form.setProcessTemplateId(template.getId());
        Approval.StartOutcome started = approval.startUp(alice, form);
        Long processId = started.processId();
        assertEquals(template.getId(), jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE id = ?", Long.class, processId));

        ProcessVo pendingRow = approvalListReader.pending(new Page<>(1, 10), zhangsan).getRecords().stream()
                .filter(row -> processId.equals(row.getId()))
                .findFirst()
                .orElseThrow();

        assertEquals(0, approvalTemplate.restorePublished(), "绑定可用时重启不重部署也不改写产物");

        assertEquals(template.getId(), approvalTemplate.read(template.getId()).getId());
        assertEquals("UPLOAD", approvalTemplate.read(template.getId()).getProcessSource());
        assertEquals(artifactPath, jdbcTemplate.queryForObject(
                "SELECT artifact_path FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, template.getId()));
        assertEquals(artifactSha, jdbcTemplate.queryForObject(
                "SELECT artifact_sha256 FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, template.getId()));
        assertEquals(definitionId, publicationDefinitionId(template.getId()));
        assertEquals(deploymentId, jdbcTemplate.queryForObject(
                "SELECT deployment_id FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, template.getId()));
        assertEquals(template.getId(), jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE id = ?", Long.class, processId));

        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(processId);
        decision.setTaskId(pendingRow.getTaskId());
        decision.setStatus(1);
        approval.approve(zhangsan, decision);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId));
    }

    @Test
    public void legacyPublishedWithoutEvidenceIsReadOnlyAndRejectedBeforeApprovalSideEffects() {
        SysUser alice = user(2L, "alice", "小艾");
        ProcessFormVo form = publishedLeaveForm();
        form.setProcessTemplateId(2L);
        form.setAttachmentDraftId("9d4ee9ae-a60f-4b07-859d-f9d43d98d261");
        form.setCcUserIds(List.of(5L));

        assertEquals("暂不可发起，需核实原审批内容", approvalTemplate.read(2L).getAvailabilityMessage());
        assertTrue(approvalTemplate.findStartable().isEmpty());
        assertThrows(RuntimeException.class, () -> approval.startUp(alice, form));

        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process_cc", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_attachment WHERE process_id IS NOT NULL", Integer.class));
        assertEquals(0, runtimeService.createProcessInstanceQuery().count());
    }

    @Test
    public void 按未发布审批模板发起DoesNotLeave审批() {
        assertNull(LoginUserInfoHelper.getUserId());

        ProcessTemplate unpublished = save病假申请();
        SysUser alice = user(2L, "alice", "小艾");
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(unpublished.getId());
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"days\":1},\"formShowData\":{\"请假天数\":1}}");

        assertThrows(RuntimeException.class, () -> approval.startUp(alice, form));
        assertTrue(approvalListReader.started(new Page<>(1, 10), alice).getRecords().isEmpty());
        assertNull(LoginUserInfoHelper.getUserId());
    }

    @Test
    public void 已发布审批模板CanStartApproval() {
        SysUser alice = user(2L, "alice", "小艾");
        ProcessTemplate template = save病假申请();
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        ProcessFormVo form = publishedLeaveForm();
        form.setProcessTemplateId(template.getId());

        approval.startUp(alice, form);

        assertEquals(1, approvalListReader.started(new Page<>(1, 10), alice).getRecords().size());
        assertEquals(审批中, approvalListReader.started(new Page<>(1, 10), alice).getRecords().get(0).getStatus());
    }

    private ProcessTemplate save病假申请() {
        ProcessTemplate template = 病假申请();
        try {
            byte[] zip = Files.readAllBytes(Path.of("target/test-process-definitions/processes/bingjia.zip")
                    .toAbsolutePath());
            ApprovalTemplate.UploadedProcessDefinition uploaded = approvalTemplate.uploadProcessDefinition(
                    new MockMultipartFile("file", "bingjia.zip", "application/zip", zip));
            template.setProcessDefinitionKey(uploaded.processDefinitionKey());
            template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        } catch (IOException e) {
            throw new IllegalStateException("测试病假流程 zip 不存在", e);
        }
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private ProcessTemplate saveUploadedTemplate(String name, String key, byte[] zip) throws IOException {
        ApprovalTemplate.UploadedProcessDefinition uploaded = approvalTemplate.uploadProcessDefinition(
                new MockMultipartFile("file", key + ".zip", "application/zip", zip));
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setProcessTypeId(1L);
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private ProcessTemplate createBusinessTemplate(String name, String businessType, String key)
            throws IOException {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setProcessTypeId(1L);
        template.setTemplatePurpose(ApprovalTemplateSupport.用途_业务);
        template.setTemplateBusinessType(businessType);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", key + ".zip", "application/zip", processDefinitionZip(key, "业务审批")));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        return template;
    }

    private ProcessTemplate saveBusinessUnpublished(String name, String businessType) {
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setProcessTypeId(1L);
        template.setTemplatePurpose(ApprovalTemplateSupport.用途_业务);
        template.setTemplateBusinessType(businessType);
        approvalTemplate.saveUnpublished(template);
        return template;
    }

    private Long bindingTemplateId(String businessType) {
        return jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_business_template "
                        + "WHERE business_type = ? AND is_deleted = 0",
                Long.class, businessType);
    }

    private String publicationDefinitionId(Long templateId) {
        return jdbcTemplate.queryForObject(
                "SELECT process_definition_id FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, templateId);
    }

    private String findStartedBusinessKey(SysUser user, Long templateId) {
        return jdbcTemplate.queryForObject(
                "SELECT CAST(id AS VARCHAR) FROM oa_process WHERE user_id = ? AND process_template_id = ? "
                        + "ORDER BY id DESC LIMIT 1",
                String.class, user.getId(), templateId);
    }

    private void assertCompetingOperationWaitsForPublication(String key, String operation) throws Exception {
        ProcessTemplate template = saveUploadedTemplate(key, key, processDefinitionZip(key, key + " 审批"));
        CountDownLatch publicationReady = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch competingStarted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        Future<?> publisher = executor.submit(() -> transaction.executeWithoutResult(status -> {
            approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
            publicationReady.countDown();
            await(allowCommit);
        }));
        Future<?> competitor;
        try {
            assertTrue(publicationReady.await(10, TimeUnit.SECONDS));
            competitor = executor.submit(() -> {
                competingStarted.countDown();
                if ("save".equals(operation)) {
                    ProcessTemplate change = new ProcessTemplate();
                    change.setId(template.getId());
                    change.setName("发布后迟到保存");
                    approvalTemplate.saveUnpublished(change);
                } else if ("delete".equals(operation)) {
                    approvalTemplate.removeUnpublished(template.getId());
                } else {
                    approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
                }
            });
            assertTrue(competingStarted.await(10, TimeUnit.SECONDS));
            String waiting = ConcurrencyContractSupport.awaitBlockedStatement(
                    jdbcTemplate, "oa_process_template", operation + " 并发操作");
            assertTrue(waiting.toUpperCase(Locale.ROOT).contains("FOR UPDATE"),
                    operation + " 应等待发布事务提交后的行锁结果: " + waiting);
            allowCommit.countDown();
            publisher.get(10, TimeUnit.SECONDS);
            ExecutionException refused = assertThrows(ExecutionException.class,
                    () -> competitor.get(10, TimeUnit.SECONDS));
            assertCompetingOperationRejection(operation, refused.getCause());
        } finally {
            allowCommit.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
        assertEquals(1, repositoryService.createProcessDefinitionQuery().processDefinitionKey(key).count());
        assertEquals(1, approvalTemplate.read(template.getId()).getStatus());
        assertEquals(key, approvalTemplate.read(template.getId()).getName());
        assertFalse(approvalTemplate.canWrite(template.getId()));
    }

    private static void assertCompetingOperationRejection(String operation, Throwable cause) {
        assertTrue(cause instanceof BusinessException,
                operation + " 并发失败应为业务拒绝，实际: " + cause);
        BusinessException rejected = (BusinessException) cause;
        assertEquals(201, rejected.getCode());
        String expected = switch (operation) {
            case "save" -> "已发布的审批模板不能保存";
            case "delete" -> "已发布的审批模板不能删除";
            case "publish" -> "已发布的审批模板不能再发布";
            default -> throw new IllegalArgumentException("未知并发操作: " + operation);
        };
        assertEquals(expected, rejected.getMessage());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("并发合同等待超时");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发合同被中断", e);
        }
    }

    private static ProcessTemplate 病假申请() {
        ProcessTemplate template = new ProcessTemplate();
        template.setName("病假申请");
        template.setProcessTypeId(1L);
        template.setProcessDefinitionKey("bingjia");
        template.setProcessDefinitionPath("processes/bingjia.zip");
        template.setDescription("员工病假");
        return template;
    }

    private static byte[] processDefinitionZip(String processDefinitionKey) throws IOException {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="flow" sourceRef="start" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(processDefinitionKey);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("approval.bpmn20.xml"));
            zip.write(bpmn.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static byte[] processDefinitionZip(String processDefinitionKey, String taskName) throws IOException {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="approval" name="%s" activiti:assignee="zhangsan"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="flow1" sourceRef="start" targetRef="approval"/>
                    <sequenceFlow id="flow2" sourceRef="approval" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(processDefinitionKey, taskName);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("approval.bpmn20.xml"));
            zip.write(bpmn.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static void copyProcessZip(String resourcePath) throws IOException {
        Path destination = Path.of("target/test-process-definitions", resourcePath).toAbsolutePath();
        Files.createDirectories(destination.getParent());
        try (InputStream source = ApprovalTemplateContractTest.class.getClassLoader()
                    .getResourceAsStream(resourcePath)) {
            if (source == null) {
                throw new IOException("流程测试 zip 不存在: " + resourcePath);
            }
            Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static ProcessFormVo publishedLeaveForm() {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(1L);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"days\":1},\"formShowData\":{\"请假天数\":1}}");
        return form;
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }

    private void clearEngineInstances() {
        runtimeService.createProcessInstanceQuery().list()
                .forEach(instance -> runtimeService.deleteProcessInstance(instance.getId(), "contract-reset"));
        historyService.createHistoricProcessInstanceQuery().list()
                .forEach(instance -> historyService.deleteHistoricProcessInstance(instance.getId()));
    }

    private void clearEngineDefinitions(String processDefinitionKey) {
        repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(processDefinitionKey)
                .list()
                .forEach(definition -> repositoryService.deleteDeployment(definition.getDeploymentId(), true));
    }

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }
}
