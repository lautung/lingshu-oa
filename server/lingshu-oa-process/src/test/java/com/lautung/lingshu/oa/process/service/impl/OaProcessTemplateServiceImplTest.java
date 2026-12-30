package com.lautung.lingshu.oa.process.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.OaBusinessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.model.process.ProcessTemplatePublication;
import com.lautung.lingshu.oa.model.process.ProcessType;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallback;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallbackRegistry;
import com.lautung.lingshu.oa.process.deployment.ProcessDeploymentEngine;
import com.lautung.lingshu.oa.process.publication.PublicationVerifier;
import com.lautung.lingshu.oa.process.publication.PublishCheckService;
import com.lautung.lingshu.oa.process.repository.OaBusinessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateDefRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplatePublicationRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.service.OaProcessApproverRuleService;
import com.lautung.lingshu.oa.process.service.OaProcessTypeService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OaProcessTemplateServiceImplTest {

    private static final String PATH = "processes/sha256/abc.zip";
    private static final String SHA = "abc";
    private static final String KEY = "leave";

    private final OaProcessTemplateRepository templateRepository =
            mock(OaProcessTemplateRepository.class);
    private final OaProcessTypeService typeService = mock(OaProcessTypeService.class);
    private final OaProcessTemplatePublicationRepository publicationRepository =
            mock(OaProcessTemplatePublicationRepository.class);
    private final ProcessDefinitionStorage storage = mock(ProcessDefinitionStorage.class);
    private final ProcessDeploymentEngine deploymentEngine = mock(ProcessDeploymentEngine.class);
    private final OaProcessApproverRuleService approverRuleService = mock(OaProcessApproverRuleService.class);
    private final OaBusinessTemplateRepository businessTemplateRepository =
            mock(OaBusinessTemplateRepository.class);
    private final OaProcessTemplateDefRepository templateDefRepository =
            mock(OaProcessTemplateDefRepository.class);
    private final BusinessApprovalCallbackRegistry callbackRegistry =
            mock(BusinessApprovalCallbackRegistry.class);
    private final PublishCheckService publishCheckService = mock(PublishCheckService.class);
    private final com.lautung.lingshu.oa.process.publication.ProcessTemplatePublishScheduleService
            publishScheduleService = mock(
                    com.lautung.lingshu.oa.process.publication.ProcessTemplatePublishScheduleService.class);

    private OaProcessTemplateServiceImpl service;

    @BeforeEach
    void injectCollaborators() throws IOException {
        service = new OaProcessTemplateServiceImpl(
                templateRepository,
                typeService,
                publicationRepository,
                storage,
                deploymentEngine,
                new PublicationVerifier(storage, deploymentEngine),
                approverRuleService,
                businessTemplateRepository,
                templateDefRepository,
                callbackRegistry,
                new com.lautung.lingshu.oa.process.design.condition.ConditionFieldProviderRegistry(List.of()),
                publishCheckService,
                publishScheduleService);
        when(publishScheduleService.latestRowsForVersions(anyCollection())).thenReturn(Map.of());
        when(callbackRegistry.get(anyString())).thenReturn(mock(BusinessApprovalCallback.class));
        when(callbackRegistry.businessTypes()).thenReturn(List.of("expense.claim"));
        when(businessTemplateRepository.listAll()).thenReturn(List.of());
        when(templateDefRepository.save(any(ProcessTemplateDef.class))).thenAnswer(invocation -> {
            ProcessTemplateDef def = invocation.getArgument(0);
            if (def.getId() == null) def.setId(100L);
            return true;
        });
        when(templateDefRepository.updateMetadata(any(), any(), any(), any(), any())).thenReturn(true);
        when(templateDefRepository.updatePurpose(any(), any(), any())).thenReturn(true);
        when(templateDefRepository.updateEnabled(any(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenReturn(true);
        when(templateDefRepository.updateCurrentVersion(any(), any())).thenReturn(true);
        // 发布/上传路径会解析上传 zip 里的 BPMN：默认给一个 start→end 的最小流程（无节点可校验）。
        when(storage.open(anyString())).thenReturn(
                new java.io.ByteArrayInputStream(minimalBpmnZip()));

        when(deploymentEngine.definitionById(anyString())).thenReturn(
                new ProcessDeploymentEngine.DefinitionSnapshot("def-1", KEY, "dep-1", false));
        when(deploymentEngine.deployVerified(anyString(), anyString(), anyString())).thenReturn(
                new ProcessDeploymentEngine.DeploymentResult("dep-1", "def-1", SHA));

        when(storage.sha256(anyString())).thenReturn(SHA);
        when(storage.isContentAddressedPath(anyString(), anyString())).thenReturn(true);
        when(storage.matchesSha256(anyString(), anyString())).thenReturn(true);
        when(storage.exists(anyString())).thenReturn(true);
        when(publicationRepository.save(any(ProcessTemplatePublication.class))).thenReturn(true);
        when(publicationRepository.updateById(any(ProcessTemplatePublication.class))).thenReturn(true);
        when(publicationRepository.listByTemplateIds(anyCollection())).thenReturn(List.of());
        when(deploymentEngine.definitionsByIds(anyCollection())).thenReturn(List.of());
        when(typeService.findByIds(anyCollection())).thenReturn(Map.of());
    }

    @Test
    void findPageDecoratesTypeNamesAndAvailability() {
        ProcessTemplate typed = template(1L, ApprovalTemplateSupport.已发布);
        typed.setProcessTypeId(2L);
        ProcessTemplate untyped = template(2L, ApprovalTemplateSupport.未发布);
        Page<ProcessTemplate> page = new Page<>(1, 10);
        page.setRecords(List.of(typed, untyped));
        ProcessType type = new ProcessType();
        type.setName("请假");
        when(templateRepository.pageAll(any())).thenReturn(page);
        when(typeService.findByIds(anyCollection())).thenReturn(Map.of(2L, type));

        Page<?> result = (Page<?>) service.findPage(new Page<>(1, 10));

        assertEquals(2, result.getRecords().size());
        assertEquals("请假", typed.getProcessTypeName());
        assertFalse(typed.getAvailableForInitiation());
        assertEquals("暂不可发起，需核实原审批内容", typed.getAvailabilityMessage());
        assertNull(untyped.getProcessTypeName());
        assertNull(untyped.getAvailabilityMessage());
    }

    @Test
    void findPageAvoidsPerTemplateQueriesAndZipReads() throws IOException {
        List<ProcessTemplate> records = new java.util.ArrayList<>();
        List<ProcessTemplatePublication> publications = new java.util.ArrayList<>();
        List<ProcessTemplateDef> defs = new java.util.ArrayList<>();
        for (long id = 1; id <= 5; id++) {
            ProcessTemplate template = publishable(id);
            template.setStatus(ApprovalTemplateSupport.已发布);
            template.setTemplateId(id);
            template.setProcessTypeId(id == 1 ? 2L : 3L);
            records.add(template);
            publications.add(publication(id));
            defs.add(def(id, ApprovalTemplateSupport.用途_通用, id));
        }
        Page<ProcessTemplate> page = new Page<>(1, 10);
        page.setRecords(records);
        when(templateRepository.pageAll(any())).thenReturn(page);
        when(templateDefRepository.listByIds(anyCollection())).thenReturn(defs);
        when(publicationRepository.listByTemplateIds(anyCollection())).thenReturn(publications);
        when(deploymentEngine.definitionsByIds(anyCollection())).thenReturn(List.of(
                new ProcessDeploymentEngine.DefinitionSnapshot("def-1", KEY, "dep-1", false)));
        ProcessType leave = new ProcessType();
        leave.setName("请假");
        ProcessType overtime = new ProcessType();
        overtime.setName("加班");
        when(typeService.findByIds(anyCollection())).thenReturn(Map.of(2L, leave, 3L, overtime));

        service.findPage(new Page<>(1, 10));

        assertEquals("请假", records.get(0).getProcessTypeName());
        assertEquals("加班", records.get(1).getProcessTypeName());
        assertTrue(records.stream().allMatch(ProcessTemplate::getAvailableForInitiation));
        verify(typeService, times(1)).findByIds(anyCollection());
        verify(publicationRepository, times(1)).listByTemplateIds(anyCollection());
        verify(deploymentEngine, times(1)).definitionsByIds(anyCollection());
        verify(typeService, never()).findById(any());
        verify(publicationRepository, never()).findByTemplateId(any());
        verify(deploymentEngine, never()).definitionById(any());
        verify(storage, never()).matchesSha256(anyString(), anyString());
    }

    @Test
    void findStartableAvoidsRepeatedPerTemplateQueriesAndZipReads() throws IOException {
        ProcessTemplate first = publishable(1L);
        first.setStatus(ApprovalTemplateSupport.已发布);
        first.setTemplateId(1L);
        first.setProcessTypeId(2L);
        ProcessTemplate second = publishable(2L);
        second.setStatus(ApprovalTemplateSupport.已发布);
        second.setTemplateId(2L);
        second.setProcessTypeId(3L);
        when(templateRepository.listByStatus(ApprovalTemplateSupport.已发布))
                .thenReturn(List.of(first, second));
        when(templateDefRepository.listByIds(anyCollection()))
                .thenReturn(List.of(def(1L, ApprovalTemplateSupport.用途_通用, 1L),
                        def(2L, ApprovalTemplateSupport.用途_通用, 2L)));
        when(publicationRepository.listByTemplateIds(anyCollection()))
                .thenReturn(List.of(publication(1L), publication(2L)));
        when(deploymentEngine.definitionsByIds(anyCollection())).thenReturn(List.of(
                new ProcessDeploymentEngine.DefinitionSnapshot("def-1", KEY, "dep-1", false)));
        ProcessType firstType = new ProcessType();
        firstType.setId(2L);
        firstType.setName("请假");
        ProcessType secondType = new ProcessType();
        secondType.setId(3L);
        secondType.setName("加班");
        when(typeService.findByIds(anyCollection())).thenReturn(Map.of(2L, firstType, 3L, secondType));

        List<ProcessType> groups = service.findStartable();

        assertEquals(2, groups.size());
        assertEquals("请假", groups.get(0).getName());
        assertEquals(List.of(first), groups.get(0).getProcessTemplateList());
        assertEquals("加班", groups.get(1).getName());
        assertTrue(groups.get(0).getProcessTemplateList().get(0).getAvailableForInitiation());
        verify(typeService, times(1)).findByIds(anyCollection());
        verify(publicationRepository, times(1)).listByTemplateIds(anyCollection());
        verify(deploymentEngine, times(1)).definitionsByIds(anyCollection());
        verify(typeService, never()).findById(any());
        verify(publicationRepository, never()).findByTemplateId(any());
        verify(deploymentEngine, never()).definitionById(any());
        verify(storage, never()).matchesSha256(anyString(), anyString());
    }

    @Test
    void readHandlesMissingTemplatesAndMissingTypes() {
        assertNull(service.read(9L));

        ProcessTemplate template = template(1L, ApprovalTemplateSupport.未发布);
        template.setProcessTypeId(2L);
        when(templateRepository.getById(1L)).thenReturn(template);
        when(typeService.findById(2L)).thenReturn(null);

        assertSame(template, service.read(1L));
        assertNull(template.getProcessTypeName());
    }

    @Test
    void findUniquePublishedRequiresExactlyOneMatch() {
        when(templateRepository.listByDefinitionKeyAndStatus(KEY, ApprovalTemplateSupport.已发布))
                .thenReturn(List.of());
        assertNull(service.findUniquePublishedByProcessDefinitionKey(KEY));

        when(templateRepository.listByDefinitionKeyAndStatus(KEY, ApprovalTemplateSupport.已发布))
                .thenReturn(List.of(template(1L, 1), template(2L, 1)));
        assertNull(service.findUniquePublishedByProcessDefinitionKey(KEY));

        ProcessTemplate unique = template(3L, ApprovalTemplateSupport.已发布);
        when(templateRepository.listByDefinitionKeyAndStatus(KEY, ApprovalTemplateSupport.已发布))
                .thenReturn(List.of(unique));
        assertSame(unique, service.findUniquePublishedByProcessDefinitionKey(KEY));
    }

    @Test
    void saveUnpublishedInsertsNewAndGuardsExistingTemplates() {
        ProcessTemplate fresh = template(null, null);
        service.saveUnpublished(fresh);
        assertEquals(ApprovalTemplateSupport.未发布, fresh.getStatus());
        verify(templateRepository).save(fresh);

        ProcessTemplate missing = template(9L, null);
        when(templateRepository.findByIdForUpdate(9L)).thenReturn(Optional.empty());
        assertEquals(201, code(() -> service.saveUnpublished(missing)));

        ProcessTemplate published = template(2L, ApprovalTemplateSupport.已发布);
        when(templateRepository.findByIdForUpdate(2L))
                .thenReturn(Optional.of(template(2L, 1)));
        assertEquals(201, code(() -> service.saveUnpublished(published)));

        ProcessTemplate editable = template(3L, ApprovalTemplateSupport.已发布);
        when(templateRepository.findByIdForUpdate(3L))
                .thenReturn(Optional.of(template(3L, 0)));
        when(templateRepository.updateVersionWithRevision(editable, 0)).thenReturn(true);
        service.saveUnpublished(editable);
        assertEquals(ApprovalTemplateSupport.未发布, editable.getStatus());
        verify(templateRepository).updateVersionWithRevision(editable, 0);

        ProcessTemplate concurrentDeleted = template(4L, ApprovalTemplateSupport.未发布);
        when(templateRepository.findByIdForUpdate(4L))
                .thenReturn(Optional.of(template(4L, 0)));
        when(templateRepository.updateVersionWithRevision(concurrentDeleted, 0)).thenReturn(false);
        assertEquals(201, code(() -> service.saveUnpublished(concurrentDeleted)));
    }

    @Test
    void publishRejectsMissingPublishedAndIncompleteTemplates() throws IOException {
        when(templateRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());
        assertEquals(201, code(() -> service.publish(1L, 0)));

        when(templateRepository.findByIdForUpdate(2L))
                .thenReturn(Optional.of(template(2L, 1)));
        assertEquals(201, code(() -> service.publish(2L, 0)));

        ProcessTemplate blankPath = template(3L, 0);
        blankPath.setProcessDefinitionPath(" ");
        blankPath.setTemplateId(3L);
        when(templateRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(blankPath));
        when(templateDefRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(def(3L, ApprovalTemplateSupport.用途_通用, null)));
        assertEquals(201, code(() -> service.publish(3L, 0)));

        ProcessTemplate unreadable = publishable(4L);
        when(templateRepository.findByIdForUpdate(4L)).thenReturn(Optional.of(unreadable));
        when(templateDefRepository.findByIdForUpdate(4L)).thenReturn(Optional.of(def(4L, ApprovalTemplateSupport.用途_通用, null)));
        when(storage.sha256(PATH)).thenThrow(new IOException("missing"));
        assertEquals(201, code(() -> service.publish(4L, 0)));

        ProcessTemplate wrongPath = publishable(5L);
        when(templateRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(wrongPath));
        when(templateDefRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(def(5L, ApprovalTemplateSupport.用途_通用, null)));
        when(storage.isContentAddressedPath(PATH, SHA)).thenReturn(false);
        assertEquals(201, code(() -> service.publish(5L, 0)));
    }

    @Test
    void publishDeploysAndRecordsThePublication() {
        ProcessTemplate template = publishable(6L);
        when(templateRepository.findByIdForUpdate(6L)).thenReturn(Optional.of(template));
        when(templateDefRepository.findByIdForUpdate(6L)).thenReturn(Optional.of(def(6L, ApprovalTemplateSupport.用途_通用, null)));
        when(templateRepository.updateVersionWithRevision(template, 0)).thenReturn(true);
        when(approverRuleService.findRules(6L)).thenReturn(List.of());

        service.publish(6L, 0);

        assertEquals(ApprovalTemplateSupport.已发布, template.getStatus());
        verify(publicationRepository).save(any(ProcessTemplatePublication.class));
        // 无规则模板的发布产物就是上传原件（旧形状不变）。
        verify(deploymentEngine).deployVerified(PATH, KEY, SHA);
    }

    @Test
    void publishMapsIllegalProcessDefinitionPathToStableBusinessFailure() throws IOException {
        ProcessTemplate template = publishable(8L);
        when(templateRepository.findByIdForUpdate(8L)).thenReturn(Optional.of(template));
        when(templateDefRepository.findByIdForUpdate(8L)).thenReturn(Optional.of(def(8L, ApprovalTemplateSupport.用途_通用, null)));
        org.mockito.Mockito.doThrow(new IllegalArgumentException("流程 zip 路径不能离开配置目录"))
                .when(storage).sha256(PATH);

        BusinessException hashing = assertThrows(BusinessException.class, () -> service.publish(8L, 0));
        assertEquals(201, hashing.getCode());
        assertEquals("流程 zip 路径无效", hashing.getMessage());

        org.mockito.Mockito.doReturn(SHA).when(storage).sha256(PATH);
        org.mockito.Mockito.doThrow(new IllegalArgumentException("流程 zip 路径不能离开配置目录"))
                .when(storage).open(PATH);

        BusinessException opening = assertThrows(BusinessException.class, () -> service.publish(8L, 0));
        assertEquals(201, opening.getCode());
        assertEquals("流程 zip 路径无效", opening.getMessage());
        verify(deploymentEngine, never()).deployVerified(anyString(), anyString(), anyString());
    }

    @Test
    void publishFailsWhenTheStatusWriteIsRejected() {
        ProcessTemplate template = publishable(6L);
        when(templateRepository.findByIdForUpdate(6L)).thenReturn(Optional.of(template));
        when(templateDefRepository.findByIdForUpdate(6L)).thenReturn(Optional.of(def(6L, ApprovalTemplateSupport.用途_通用, null)));
        when(templateRepository.updateVersionWithRevision(template, 0)).thenReturn(false);

        assertEquals(201, code(() -> service.publish(6L, 0)));
    }

    @Test
    void saveUnpublishedVisualValidatesDesignAndStoresDefinition() {
        ProcessTemplate fresh = new ProcessTemplate();
        fresh.setName("可视化审批");
        fresh.setProcessTypeId(2L);
        fresh.setProcessSource(ApprovalTemplateSupport.来源_可视化);
        fresh.setDesignDefinition("{\"version\":1,\"nodes\":[]}");

        service.saveUnpublished(fresh);

        assertEquals(ApprovalTemplateSupport.来源_可视化, fresh.getProcessSource());
        assertEquals("{\"version\":1,\"nodes\":[]}", fresh.getDesignDefinition());
        verify(templateRepository).save(fresh);

        ProcessTemplate broken = new ProcessTemplate();
        broken.setName("损坏设计");
        broken.setProcessTypeId(2L);
        broken.setProcessSource(ApprovalTemplateSupport.来源_可视化);
        broken.setDesignDefinition("{broken");
        BusinessException invalid = assertThrows(BusinessException.class,
                () -> service.saveUnpublished(broken));
        assertEquals(201, invalid.getCode());
        assertEquals("流程设计定义无法解析", invalid.getMessage());
        verify(templateRepository, never()).save(broken);

        ProcessTemplate existing = template(21L, ApprovalTemplateSupport.未发布);
        existing.setTemplateId(100L);
        existing.setProcessSource(ApprovalTemplateSupport.来源_可视化);
        ProcessTemplate update = new ProcessTemplate();
        update.setId(21L);
        update.setRevision(0);
        update.setName("改名");
        update.setDesignDefinition("{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"APPROVAL\",\"name\":\"审批\"}]}");
        when(templateRepository.findByIdForUpdate(21L)).thenReturn(Optional.of(existing));
        when(templateRepository.updateVersionWithRevision(update, 0)).thenReturn(true);
        when(templateDefRepository.getById(100L))
                .thenReturn(def(100L, ApprovalTemplateSupport.用途_通用, null));

        service.saveUnpublished(update);

        verify(templateRepository).updateVersionWithRevision(update, 0);
        assertEquals(ApprovalTemplateSupport.来源_可视化, update.getProcessSource());
    }

    @Test
    void publishVisualGeneratesFrozenArtifactAndSwitchesCurrentVersion() throws IOException {
        ProcessTemplate template = template(20L, ApprovalTemplateSupport.未发布);
        template.setTemplateId(20L);
        template.setVersionNo(1);
        template.setProcessTypeId(2L);
        template.setProcessSource(ApprovalTemplateSupport.来源_可视化);
        template.setDesignDefinition("""
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """);
        when(templateRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(template));
        when(templateRepository.updateVersionWithRevision(template, 0)).thenReturn(true);
        when(templateDefRepository.findByIdForUpdate(20L))
                .thenReturn(Optional.of(def(20L, ApprovalTemplateSupport.用途_通用, null)));
        List<String> storedNames = new java.util.ArrayList<>();
        when(storage.store(anyString(), any(byte[].class))).thenAnswer(invocation -> {
            String filename = invocation.getArgument(0);
            storedNames.add(filename);
            byte[] content = invocation.getArgument(1);
            String sha = Integer.toHexString(java.util.Arrays.hashCode(content));
            return new ProcessDefinitionStorage.UploadedProcessDefinition(
                    "processes/sha256/" + sha + ".zip", filename.substring(0, filename.length() - 4), sha);
        });
        when(storage.sha256(anyString())).thenAnswer(invocation -> {
            String path = invocation.getArgument(0);
            return path.substring("processes/sha256/".length(), path.length() - 4);
        });
        when(deploymentEngine.deployVerified(anyString(), anyString(), anyString())).thenAnswer(invocation ->
                new ProcessDeploymentEngine.DeploymentResult(
                        "dep-visual", "def-visual", invocation.getArgument(2)));

        service.publish(20L, 0);

        assertEquals(2, storedNames.size(), "先生成 BPMN 基座，再合成冻结 sidecar 发布产物");
        assertEquals("visual_20_v1.zip", storedNames.get(0));
        assertEquals("visual_20_v1.zip", storedNames.get(1));
        assertEquals("visual_20_v1", template.getProcessDefinitionKey());
        assertEquals(ApprovalTemplateSupport.已发布, template.getStatus());
        org.mockito.ArgumentCaptor<ProcessTemplatePublication> publicationCaptor =
                org.mockito.ArgumentCaptor.forClass(ProcessTemplatePublication.class);
        verify(publicationRepository).save(publicationCaptor.capture());
        assertEquals("visual_20_v1", publicationCaptor.getValue().getProcessDefinitionKey());
        assertTrue(publicationCaptor.getValue().getArtifactPath().startsWith("processes/sha256/"));
        verify(deploymentEngine).deployVerified(
                publicationCaptor.getValue().getArtifactPath(), "visual_20_v1",
                publicationCaptor.getValue().getArtifactSha256());
        verify(approverRuleService).validateForPublish(any(), any());
    }

    @Test
    void publishVisualRejectsIncompleteDesignBeforeDeployment() {
        ProcessTemplate noNodes = template(22L, ApprovalTemplateSupport.未发布);
        noNodes.setTemplateId(22L);
        noNodes.setVersionNo(1);
        noNodes.setProcessSource(ApprovalTemplateSupport.来源_可视化);
        noNodes.setDesignDefinition("{\"version\":1,\"nodes\":[]}");
        when(templateRepository.findByIdForUpdate(22L)).thenReturn(Optional.of(noNodes));
        when(templateDefRepository.findByIdForUpdate(22L))
                .thenReturn(Optional.of(def(22L, ApprovalTemplateSupport.用途_通用, null)));

        BusinessException empty = assertThrows(BusinessException.class, () -> service.publish(22L, 0));
        assertEquals(201, empty.getCode());
        assertEquals("流程至少需要一个审批节点", empty.getMessage());
        verify(deploymentEngine, never()).deployVerified(anyString(), anyString(), anyString());

        ProcessTemplate missingApprover = template(23L, ApprovalTemplateSupport.未发布);
        missingApprover.setTemplateId(23L);
        missingApprover.setVersionNo(1);
        missingApprover.setProcessSource(ApprovalTemplateSupport.来源_可视化);
        missingApprover.setDesignDefinition("""
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"部门审批"}]}
                """);
        when(templateRepository.findByIdForUpdate(23L)).thenReturn(Optional.of(missingApprover));
        when(templateDefRepository.findByIdForUpdate(23L))
                .thenReturn(Optional.of(def(23L, ApprovalTemplateSupport.用途_通用, null)));

        BusinessException missing = assertThrows(BusinessException.class, () -> service.publish(23L, 0));
        assertEquals(201, missing.getCode());
        assertEquals("审批节点[部门审批]缺少审批人来源", missing.getMessage());
        verify(deploymentEngine, never()).deployVerified(anyString(), anyString(), anyString());
    }

    @Test
    void removeUnpublishedHandlesEveryStatus() {
        service.removeUnpublished(1L); // missing template is a no-op

        when(templateRepository.findByIdForUpdate(2L))
                .thenReturn(Optional.of(template(2L, 1)));
        assertEquals(201, code(() -> service.removeUnpublished(2L)));

        when(templateRepository.findByIdForUpdate(3L))
                .thenReturn(Optional.of(template(3L, 0)));
        service.removeUnpublished(3L);
        verify(templateRepository).removeById(3L);
        verify(approverRuleService).removeAll(3L);
    }

    @Test
    void findStartableGroupsAvailableTemplatesByType() {
        ProcessTemplate typed = publishable(1L);
        typed.setStatus(ApprovalTemplateSupport.已发布);
        typed.setTemplateId(1L);
        ProcessTemplate untyped = publishable(2L);
        untyped.setStatus(ApprovalTemplateSupport.已发布);
        untyped.setTemplateId(2L);
        untyped.setProcessTypeId(null);
        when(templateRepository.listByStatus(ApprovalTemplateSupport.已发布))
                .thenReturn(List.of(typed, untyped));
        when(templateDefRepository.listByIds(anyCollection()))
                .thenReturn(List.of(def(1L, ApprovalTemplateSupport.用途_通用, 1L),
                        def(2L, ApprovalTemplateSupport.用途_通用, 2L)));
        when(publicationRepository.listByTemplateIds(anyCollection()))
                .thenReturn(List.of(publication(1L)));
        when(deploymentEngine.definitionsByIds(anyCollection())).thenReturn(List.of(
                new ProcessDeploymentEngine.DefinitionSnapshot("def-1", KEY, "dep-1", false)));
        ProcessType type = new ProcessType();
        type.setId(2L);
        when(typeService.findByIds(anyCollection())).thenReturn(Map.of(2L, type));

        List<ProcessType> groups = service.findStartable();

        assertEquals(1, groups.size());
        assertEquals(1, groups.get(0).getProcessTemplateList().size());
    }

    @Test
    void findStartableExcludesTemplatesMappedToBusinessTypes() {
        ProcessTemplate business = publishable(3L);
        business.setStatus(ApprovalTemplateSupport.已发布);
        business.setTemplateId(3L);
        when(templateRepository.listByStatus(ApprovalTemplateSupport.已发布))
                .thenReturn(List.of(business));
        OaBusinessTemplate mapping = new OaBusinessTemplate();
        mapping.setProcessTemplateId(3L);
        when(businessTemplateRepository.listAll()).thenReturn(List.of(mapping));

        // 通用发起只保留无专用单据的模板（ADR 0066）；业务模板从域内发起页走。
        assertTrue(service.findStartable().isEmpty());
    }

    @Test
    void canWriteRequiresAStoredTemplate() {
        when(templateRepository.getById(1L)).thenReturn(null);
        assertFalse(service.canWrite(1L));

        when(templateRepository.getById(2L))
                .thenReturn(template(2L, ApprovalTemplateSupport.已发布));
        assertFalse(service.canWrite(2L));

        when(templateRepository.getById(3L))
                .thenReturn(template(3L, ApprovalTemplateSupport.未发布));
        assertTrue(service.canWrite(3L));
    }

    @Test
    void saveUnpublishedCreatesTemplateLayerAndFirstVersion() {
        ProcessTemplate fresh = template(null, null);
        fresh.setProcessTypeId(2L);
        fresh.setIconUrl("icon.png");
        fresh.setDescription("说明");

        service.saveUnpublished(fresh);

        assertEquals(ApprovalTemplateSupport.未发布, fresh.getStatus());
        assertEquals(100L, fresh.getTemplateId());
        assertEquals(1, fresh.getVersionNo());
        assertEquals(ApprovalTemplateSupport.来源_上传, fresh.getProcessSource());
        org.mockito.ArgumentCaptor<ProcessTemplateDef> defCaptor =
                org.mockito.ArgumentCaptor.forClass(ProcessTemplateDef.class);
        verify(templateDefRepository).save(defCaptor.capture());
        ProcessTemplateDef def = defCaptor.getValue();
        assertEquals("请假模板", def.getName());
        assertEquals(2L, def.getProcessTypeId());
        assertEquals("icon.png", def.getIconUrl());
        assertEquals("说明", def.getDescription());
        assertEquals(ApprovalTemplateSupport.用途_通用, def.getPurpose());
        assertEquals(1, def.getEnabled());
        verify(templateRepository).save(fresh);
    }

    @Test
    void readTemplateDistinguishesTemplateFromVersionsAndFlagsUnknownPurpose() {
        ProcessTemplateDef def = def(9L, ApprovalTemplateSupport.用途_待核实, 11L);
        def.setName("旧模板");
        def.setEnabled(1);
        when(templateDefRepository.getById(9L)).thenReturn(def);
        ProcessTemplate current = template(11L, ApprovalTemplateSupport.已发布);
        current.setTemplateId(9L);
        current.setVersionNo(1);
        current.setProcessSource(ApprovalTemplateSupport.来源_上传);
        ProcessTemplate unpublished = template(12L, ApprovalTemplateSupport.未发布);
        unpublished.setTemplateId(9L);
        unpublished.setVersionNo(2);
        unpublished.setProcessSource(ApprovalTemplateSupport.来源_可视化);
        when(templateRepository.listByTemplateId(9L)).thenReturn(List.of(current, unpublished));
        when(typeService.findById(2L)).thenReturn(null);

        com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo detail =
                service.readTemplate(9L);

        assertEquals(9L, detail.getId());
        assertEquals("旧模板", detail.getName());
        assertEquals(ApprovalTemplateSupport.用途_待核实, detail.getPurpose());
        assertTrue(detail.getEnabled());
        assertEquals(11L, detail.getCurrentVersionId());
        assertEquals(12L, detail.getUnpublishedVersionId());
        assertTrue(detail.getPurposeReviewRequired());
        assertTrue(detail.getPurposeReviewMessage().contains("核实"));
        assertEquals(2, detail.getVersions().size());
        assertTrue(detail.getVersions().get(0).getCurrentVersion());
        assertEquals(1, detail.getVersions().get(0).getVersionNo());
        assertEquals(ApprovalTemplateSupport.来源_可视化, detail.getVersions().get(1).getProcessSource());
        assertFalse(detail.getVersions().get(1).getCurrentVersion());
    }

    @Test
    void templateLayerEndpointsOperateDefEvenWhenVersionIdCollidesWithAnotherDefId() {
        ProcessTemplateDef defA = def(50L, ApprovalTemplateSupport.用途_通用, null);
        when(templateDefRepository.getById(50L)).thenReturn(defA);
        when(templateDefRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(defA));
        ProcessTemplate versionB = template(50L, ApprovalTemplateSupport.已发布);
        versionB.setTemplateId(60L);
        versionB.setVersionNo(1);
        when(templateRepository.getById(50L)).thenReturn(versionB);
        when(templateRepository.listByTemplateId(50L)).thenReturn(List.of());
        when(publicationRepository.listByTemplateIds(anyCollection())).thenReturn(List.of());
        when(templateDefRepository.updatePurpose(50L, "BUSINESS", "expense.claim"))
                .thenAnswer(invocation -> {
                    defA.setPurpose("BUSINESS");
                    defA.setBusinessType("expense.claim");
                    return true;
                });
        when(templateDefRepository.updateEnabled(50L, false)).thenAnswer(invocation -> {
            defA.setEnabled(0);
            return true;
        });

        com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo detail = service.readTemplate(50L);
        assertTrue(detail != null);
        assertEquals(50L, detail.getId());

        com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo updated =
                service.updatePurpose(50L, ApprovalTemplateSupport.用途_业务, "expense.claim");
        assertEquals("BUSINESS", updated.getPurpose());
        verify(templateDefRepository).updatePurpose(50L, "BUSINESS", "expense.claim");

        com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo disabled =
                service.setEnabled(50L, false);
        assertTrue(disabled != null);
        verify(templateDefRepository).updateEnabled(50L, false);
    }

    @Test
    void createRevisionTreatsInputAsTemplateDefIdAndDoesNotCopyCollidingVersion() {
        when(templateRepository.lockByTemplateId(50L)).thenReturn(List.of());
        ProcessTemplateDef defA = def(50L, ApprovalTemplateSupport.用途_通用, null);
        when(templateDefRepository.getById(50L)).thenReturn(defA);
        ProcessTemplate versionB = template(50L, ApprovalTemplateSupport.已发布);
        versionB.setTemplateId(60L);
        versionB.setVersionNo(1);
        when(templateRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(versionB));
        when(templateRepository.getById(50L)).thenReturn(versionB);
        when(templateRepository.lockByTemplateId(60L)).thenReturn(List.of(versionB));
        ProcessTemplateDef defB = def(60L, ApprovalTemplateSupport.用途_通用, 50L);
        when(templateDefRepository.getById(60L)).thenReturn(defB);
        when(templateRepository.maxVersionNo(60L)).thenReturn(1);
        when(templateRepository.save(any(ProcessTemplate.class))).thenReturn(true);

        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.createRevision(50L));

        assertEquals(201, failure.getCode());
        assertEquals("模板尚未发布生效，无法创建新版本", failure.getMessage());
        verify(templateRepository, never()).save(any(ProcessTemplate.class));
    }

    @Test
    void readTemplateVerifiesAllVersionsInOneBatchAndHonorsInitiationThresholds() {
        ProcessTemplateDef def = def(70L, ApprovalTemplateSupport.用途_通用, 71L);
        when(templateDefRepository.getById(70L)).thenReturn(def);
        ProcessTemplate publishedFirst = template(71L, ApprovalTemplateSupport.已发布);
        publishedFirst.setTemplateId(70L);
        publishedFirst.setVersionNo(1);
        ProcessTemplate publishedSecond = template(72L, ApprovalTemplateSupport.已发布);
        publishedSecond.setTemplateId(70L);
        publishedSecond.setVersionNo(2);
        ProcessTemplate draft = template(73L, ApprovalTemplateSupport.未发布);
        draft.setTemplateId(70L);
        draft.setVersionNo(3);
        when(templateRepository.listByTemplateId(70L))
                .thenReturn(List.of(publishedFirst, publishedSecond, draft));
        when(publicationRepository.listByTemplateIds(anyCollection()))
                .thenReturn(List.of(publication(71L), publication(72L)));

        PublicationVerifier verifier = mock(PublicationVerifier.class);
        PublicationVerifier.Verdict usable = new PublicationVerifier.Verdict(null,
                new PublicationVerifier.Binding.Usable(
                        new PublicationVerifier.Definition("def-1", KEY, "dep-1", false)));
        PublicationVerifier.Verdict missing = new PublicationVerifier.Verdict(null,
                new PublicationVerifier.Binding.DefinitionMissing());
        when(verifier.verifyForListing(anyCollection(), anyMap()))
                .thenReturn(Map.of(71L, usable, 72L, missing));
        OaProcessTemplateServiceImpl batchService = new OaProcessTemplateServiceImpl(
                templateRepository, typeService, publicationRepository, storage, deploymentEngine,
                verifier, approverRuleService, businessTemplateRepository, templateDefRepository,
                callbackRegistry,
                new com.lautung.lingshu.oa.process.design.condition.ConditionFieldProviderRegistry(List.of()),
                publishCheckService,
                publishScheduleService);

        com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo detail =
                batchService.readTemplate(70L);

        assertTrue(detail.getVersions().get(0).getAvailableForInitiation());
        assertFalse(detail.getVersions().get(1).getAvailableForInitiation());
        assertFalse(detail.getVersions().get(2).getAvailableForInitiation());
        verify(verifier, times(1)).verifyForListing(anyCollection(), anyMap());
        verify(verifier, never()).verify(any(), any());
        verify(publicationRepository, times(1)).listByTemplateIds(anyCollection());
        verify(publicationRepository, never()).findByTemplateId(any());
    }

    @Test
    void readTemplateHandlesMissingTemplate() {
        assertNull(service.readTemplate(404L));
        when(templateDefRepository.getById(404L)).thenReturn(null);
        when(templateRepository.getById(404L)).thenReturn(null);
        assertNull(service.readTemplate(404L));
    }

    @Test
    void resolveForInitiationRejectsUnknownPurpose() {
        ProcessTemplate template = publishable(3L);
        template.setStatus(ApprovalTemplateSupport.已发布);
        template.setTemplateId(3L);
        when(templateRepository.getById(3L)).thenReturn(template);
        when(templateDefRepository.getById(3L))
                .thenReturn(def(3L, ApprovalTemplateSupport.用途_待核实, 3L));
        when(publicationRepository.findByTemplateId(3L))
                .thenReturn(Optional.of(publication(3L)));

        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.resolveForInitiation(3L));

        assertEquals(201, failure.getCode());
        assertEquals("暂不可发起，需核实模板用途或关系", failure.getMessage());
    }

    @Test
    void uploadProcessDefinitionDelegatesToStorage() throws IOException {
        when(storage.store(any())).thenReturn(
                new ProcessDefinitionStorage.UploadedProcessDefinition(PATH, KEY, SHA));

        OaProcessTemplateServiceImpl.UploadedProcessDefinition uploaded =
                service.uploadProcessDefinition(new MockMultipartFile("file", "leave.zip",
                        "application/zip", new byte[] {1}));

        assertEquals(PATH, uploaded.processDefinitionPath());
        assertEquals(KEY, uploaded.processDefinitionKey());
        assertEquals(List.of(), uploaded.userTasks(), "最小流程没有 userTask");
    }

    /** start→end 的最小 BPMN zip：让发布校验与上传解析在没有规则时平滑通过。 */
    private static byte[] minimalBpmnZip() {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="leave" isExecutable="true">
                    <startEvent id="start"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="flow" sourceRef="start" targetRef="end"/>
                  </process>
                </definitions>
                """;
        try {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try (java.util.zip.ZipOutputStream zip =
                         new java.util.zip.ZipOutputStream(bytes, java.nio.charset.StandardCharsets.UTF_8)) {
                zip.putNextEntry(new java.util.zip.ZipEntry("leave.bpmn20.xml"));
                zip.write(bpmn.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void resolveForInitiationRejectsUnpublishedAndUnverifiableTemplates() {
        when(templateRepository.getById(1L)).thenReturn(null);
        assertEquals(201, code(() -> service.resolveForInitiation(1L)));

        when(templateRepository.getById(2L))
                .thenReturn(template(2L, ApprovalTemplateSupport.未发布));
        assertEquals(201, code(() -> service.resolveForInitiation(2L)));

        when(templateRepository.getById(3L))
                .thenReturn(template(3L, ApprovalTemplateSupport.已发布));
        when(publicationRepository.findByTemplateId(3L)).thenReturn(Optional.empty());
        assertEquals(201, code(() -> service.resolveForInitiation(3L)));

        ProcessTemplate template = publishable(4L);
        template.setStatus(ApprovalTemplateSupport.已发布);
        when(templateRepository.getById(4L)).thenReturn(template);
        ProcessTemplatePublication noPath = publication(4L);
        noPath.setArtifactPath("");
        when(publicationRepository.findByTemplateId(4L)).thenReturn(Optional.of(noPath));
        assertEquals(201, code(() -> service.resolveForInitiation(4L)));

        ProcessTemplatePublication noDefinition = publication(4L);
        noDefinition.setProcessDefinitionId("");
        when(publicationRepository.findByTemplateId(4L)).thenReturn(Optional.of(noDefinition));
        assertEquals(201, code(() -> service.resolveForInitiation(4L)));
    }

    @Test
    void resolveForInitiationReturnsTheVerifiedDefinition() {
        ProcessTemplate template = publishable(5L);
        template.setStatus(ApprovalTemplateSupport.已发布);
        template.setTemplateId(5L);
        when(templateRepository.getById(5L)).thenReturn(template);
        when(templateDefRepository.getById(5L))
                .thenReturn(def(5L, ApprovalTemplateSupport.用途_通用, 5L));
        when(publicationRepository.findByTemplateId(5L))
                .thenReturn(Optional.of(publication(5L)));

        OaProcessTemplateServiceImpl.PublishedApproval approval = service.resolveForInitiation(5L);

        assertSame(template, approval.template());
        assertEquals("def-1", approval.processDefinitionId());
    }

    @Test
    void resolveForInitiationRejectsNonCurrentVersion() {
        ProcessTemplate template = publishable(7L);
        template.setStatus(ApprovalTemplateSupport.已发布);
        template.setTemplateId(7L);
        when(templateRepository.getById(7L)).thenReturn(template);
        when(templateDefRepository.getById(7L))
                .thenReturn(def(7L, ApprovalTemplateSupport.用途_通用, 8L));
        when(publicationRepository.findByTemplateId(7L))
                .thenReturn(Optional.of(publication(7L)));

        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.resolveForInitiation(7L));

        assertEquals(201, failure.getCode());
        assertEquals("审批模板已更新，请核对新版后重新提交", failure.getMessage());
    }

    @Test
    void resolveForInitiationRejectsIncompleteDeploymentBinding() {
        ProcessTemplate template = publishable(7L);
        template.setStatus(ApprovalTemplateSupport.已发布);
        when(templateRepository.getById(7L)).thenReturn(template);
        ProcessTemplatePublication missingDeployment = publication(7L);
        missingDeployment.setDeploymentId("");
        when(publicationRepository.findByTemplateId(7L))
                .thenReturn(Optional.of(missingDeployment));

        // 发布即写入部署绑定；缺失说明记录不完整，恢复补齐前不可发起（行为保持）。
        assertEquals(201, code(() -> service.resolveForInitiation(7L)));
    }

    @Test
    void findPageMarksPublishedTemplatesWithCompletePublicationAvailable() {
        ProcessTemplate published = publishable(8L);
        published.setStatus(ApprovalTemplateSupport.已发布);
        published.setTemplateId(8L);
        Page<ProcessTemplate> page = new Page<>(1, 10);
        page.setRecords(List.of(published));
        when(templateRepository.pageAll(any())).thenReturn(page);
        when(templateDefRepository.listByIds(anyCollection()))
                .thenReturn(List.of(def(8L, ApprovalTemplateSupport.用途_通用, 8L)));
        when(publicationRepository.listByTemplateIds(anyCollection()))
                .thenReturn(List.of(publication(8L)));
        when(deploymentEngine.definitionsByIds(anyCollection())).thenReturn(List.of(
                new ProcessDeploymentEngine.DefinitionSnapshot("def-1", KEY, "dep-1", false)));

        service.findPage(new Page<>(1, 10));

        assertTrue(published.getAvailableForInitiation());
        assertNull(published.getAvailabilityMessage());
    }

    @Test
    void restorePublishedStopsOnBrokenEvidence() {
        when(templateRepository.listPublishedForUpdate())
                .thenReturn(List.of(template(1L, 1)));
        ProcessTemplatePublication broken = publication(1L);
        broken.setArtifactSha256(" ");
        when(publicationRepository.findByTemplateId(1L)).thenReturn(Optional.of(broken));

        BusinessException failure = assertThrows(BusinessException.class, service::restorePublished);

        assertEquals(201, failure.getCode());
        // 证据问题分支：停止文案逐字，「切库恢复停止：…（理由）」内嵌结构保留。
        assertEquals("切库恢复停止：审批模板 1 暂不可发起，需核实原审批内容（缺少发布产物校验值）",
                failure.getMessage());
        verify(deploymentEngine, never()).deployVerified(anyString(), anyString(), anyString());
    }

    @Test
    void restorePublishedRejectsMismatchedOrSuspendedDefinitions() {
        ProcessTemplate template = publishable(2L);
        when(templateRepository.listPublishedForUpdate()).thenReturn(List.of(template));
        when(publicationRepository.findByTemplateId(2L))
                .thenReturn(Optional.of(publication(2L)));

        when(deploymentEngine.definitionById("def-1")).thenReturn(
                new ProcessDeploymentEngine.DefinitionSnapshot("def-1", "other", "dep-1", false));
        BusinessException mismatched = assertThrows(BusinessException.class, service::restorePublished);
        assertEquals(201, mismatched.getCode());
        // 绑定不一致分支：停止文案逐字。
        assertEquals("切库恢复停止：审批模板发布绑定与流程定义不一致", mismatched.getMessage());

        when(deploymentEngine.definitionById("def-1")).thenReturn(
                new ProcessDeploymentEngine.DefinitionSnapshot("def-1", KEY, "dep-1", true));
        assertEquals(201, code(service::restorePublished));
    }

    @Test
    void restorePublishedBackfillsTheDeploymentIdFromTheUsableVerdict() {
        ProcessTemplate template = publishable(3L);
        when(templateRepository.listPublishedForUpdate()).thenReturn(List.of(template));
        ProcessTemplatePublication missingDeployment = publication(3L);
        missingDeployment.setDeploymentId("");
        when(publicationRepository.findByTemplateId(3L))
                .thenReturn(Optional.of(missingDeployment));

        assertEquals(1, service.restorePublished());

        // 可用且部署绑定空：按记录 definitionId 查得的引擎定义回填部署绑定（可靠依据非猜测）。
        assertEquals("dep-1", missingDeployment.getDeploymentId());
        assertEquals("def-1", missingDeployment.getProcessDefinitionId());
        verify(publicationRepository).updateById(missingDeployment);
        verify(deploymentEngine, never()).deployVerified(anyString(), anyString(), anyString());
        // 编排不自拼比对：一次 verify 一次引擎查询，不再重复查。
        verify(deploymentEngine, times(1)).definitionById(anyString());
    }

    @Test
    void restorePublishedRedeploysThroughThePortWhenTheDefinitionIsMissing() {
        ProcessTemplate template = publishable(4L);
        when(templateRepository.listPublishedForUpdate()).thenReturn(List.of(template));
        ProcessTemplatePublication missingDefinition = publication(4L);
        when(publicationRepository.findByTemplateId(4L))
                .thenReturn(Optional.of(missingDefinition));
        when(deploymentEngine.definitionById("def-1")).thenReturn(null);
        when(deploymentEngine.deployVerified(anyString(), anyString(), anyString())).thenReturn(
                new ProcessDeploymentEngine.DeploymentResult("dep-2", "def-2", SHA));

        assertEquals(1, service.restorePublished());

        // 定义缺失：经 port 重部署，重取的部署与定义 id 落库。
        verify(deploymentEngine).deployVerified(PATH, KEY, SHA);
        assertEquals("dep-2", missingDefinition.getDeploymentId());
        assertEquals("def-2", missingDefinition.getProcessDefinitionId());
        verify(publicationRepository).updateById(missingDefinition);
        verify(deploymentEngine, times(1)).definitionById(anyString());
    }

    @Test
    void restorePublishedLeavesCompleteUsableBindingsUntouched() {
        ProcessTemplate template = publishable(5L);
        when(templateRepository.listPublishedForUpdate()).thenReturn(List.of(template));
        when(publicationRepository.findByTemplateId(5L))
                .thenReturn(Optional.of(publication(5L)));

        assertEquals(0, service.restorePublished());

        verify(publicationRepository, never()).updateById(any(ProcessTemplatePublication.class));
        verify(deploymentEngine, never()).deployVerified(anyString(), anyString(), anyString());
        verify(deploymentEngine, times(1)).definitionById("def-1");
    }

    @Test
    void setEnabledDisableWritesOnlyEnabledColumnWithoutTouchingVersions() {
        ProcessTemplateDef def = def(10L, ApprovalTemplateSupport.用途_通用, 11L);
        when(templateDefRepository.getById(10L)).thenReturn(def);
        ProcessTemplate version = template(11L, ApprovalTemplateSupport.已发布);
        version.setTemplateId(10L);
        when(templateRepository.listByTemplateId(10L)).thenReturn(List.of(version));

        service.setEnabled(10L, false);

        verify(templateDefRepository).updateEnabled(10L, false);
        verify(templateDefRepository, never()).updateById(any(ProcessTemplateDef.class));
        verify(templateRepository, never()).updateById(any(ProcessTemplate.class));
        verify(templateRepository, never()).save(any(ProcessTemplate.class));
    }

    @Test
    void setEnabledEnableRequiresUsableEvidenceAndUpdatesEnabledColumn() {
        ProcessTemplateDef def = def(20L, ApprovalTemplateSupport.用途_通用, 21L);
        def.setEnabled(0);
        when(templateDefRepository.getById(20L)).thenReturn(def);
        ProcessTemplate version = template(21L, ApprovalTemplateSupport.已发布);
        version.setTemplateId(20L);
        when(templateRepository.getById(21L)).thenReturn(version);
        when(publicationRepository.findByTemplateId(21L)).thenReturn(Optional.empty());

        BusinessException broken = assertThrows(BusinessException.class,
                () -> service.setEnabled(20L, true));
        assertEquals(201, broken.getCode());
        assertEquals("暂不可发起，需核实原审批内容", broken.getMessage());
        verify(templateDefRepository, never()).updateEnabled(20L, true);

        when(publicationRepository.findByTemplateId(21L)).thenReturn(Optional.of(publication(21L)));
        when(templateRepository.listByTemplateId(20L)).thenReturn(List.of(version));
        when(templateDefRepository.updateEnabled(20L, true)).thenAnswer(invocation -> {
            def.setEnabled(1);
            return true;
        });

        com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo detail =
                service.setEnabled(20L, true);

        assertTrue(Boolean.TRUE.equals(detail.getEnabled()));
        verify(templateDefRepository).updateEnabled(20L, true);
        verify(templateDefRepository, never()).updateById(any(ProcessTemplateDef.class));
    }

    @Test
    void updatePurposeWritesOnlyPurposeColumnsWithoutTouchingEnabledOrCurrentVersion() {
        ProcessTemplateDef def = def(30L, ApprovalTemplateSupport.用途_通用, null);
        def.setEnabled(0);
        when(templateDefRepository.findByIdForUpdate(30L)).thenReturn(Optional.of(def));
        when(templateDefRepository.getById(30L)).thenReturn(def);
        when(templateRepository.listByTemplateId(30L)).thenReturn(List.of());

        service.updatePurpose(30L, ApprovalTemplateSupport.用途_业务, "expense.claim");

        verify(templateDefRepository).updatePurpose(30L, "BUSINESS", "expense.claim");
        verify(templateDefRepository, never()).updateById(any(ProcessTemplateDef.class));
        verify(templateDefRepository, never()).updateEnabled(any(), org.mockito.ArgumentMatchers.anyBoolean());
        verify(templateDefRepository, never()).updateCurrentVersion(any(), any());
    }

    @Test
    void saveExistingVersionPatchesMetadataAndOnlyWritesPurposeWhenRequested() {
        ProcessTemplate existing = template(40L, ApprovalTemplateSupport.未发布);
        existing.setTemplateId(41L);
        existing.setVersionNo(1);
        existing.setName("旧名称");
        when(templateRepository.findByIdForUpdate(40L)).thenReturn(Optional.of(existing));
        ProcessTemplateDef def = def(41L, ApprovalTemplateSupport.用途_通用, null);
        when(templateDefRepository.findByIdForUpdate(41L)).thenReturn(Optional.of(def));
        when(templateDefRepository.getById(41L)).thenReturn(def);
        ProcessTemplate update = template(40L, ApprovalTemplateSupport.未发布);
        update.setRevision(0);
        update.setName("新名称");
        when(templateRepository.updateVersionWithRevision(update, 0)).thenReturn(true);

        service.saveUnpublished(update);

        verify(templateDefRepository).updateMetadata(41L, "新名称", null, null, null);
        verify(templateDefRepository, never()).updatePurpose(any(), any(), any());
        verify(templateDefRepository, never()).updateById(any(ProcessTemplateDef.class));

        ProcessTemplate purposeUpdate = template(40L, ApprovalTemplateSupport.未发布);
        purposeUpdate.setRevision(0);
        purposeUpdate.setTemplatePurpose(ApprovalTemplateSupport.用途_业务);
        purposeUpdate.setTemplateBusinessType("expense.claim");
        when(templateRepository.updateVersionWithRevision(purposeUpdate, 0)).thenReturn(true);
        service.saveUnpublished(purposeUpdate);

        verify(templateDefRepository).updatePurpose(41L, "BUSINESS", "expense.claim");
        verify(templateDefRepository, never()).updateById(any(ProcessTemplateDef.class));
    }

    @Test
    void publishWritesOnlyCurrentVersionColumnWithoutTouchingEnabled() {
        ProcessTemplate template = publishable(50L);
        when(templateRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(template));
        ProcessTemplateDef def = def(50L, ApprovalTemplateSupport.用途_通用, null);
        def.setEnabled(0);
        when(templateDefRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(def));
        when(templateRepository.updateVersionWithRevision(template, 0)).thenReturn(true);
        when(approverRuleService.findRules(50L)).thenReturn(List.of());

        service.publish(50L, 0);

        verify(templateDefRepository).updateCurrentVersion(50L, 50L);
        verify(templateDefRepository, never()).updateById(any(ProcessTemplateDef.class));
    }

    private int code(org.junit.jupiter.api.function.Executable executable) {
        return assertThrows(BusinessException.class, executable).getCode();
    }

    private ProcessTemplate template(Long id, Integer status) {
        ProcessTemplate template = new ProcessTemplate();
        template.setId(id);
        template.setStatus(status);
        template.setName("请假模板");
        template.setProcessDefinitionKey(KEY);
        template.setRevision(0);
        return template;
    }

    private ProcessTemplate publishable(Long id) {
        ProcessTemplate template = template(id, ApprovalTemplateSupport.未发布);
        template.setProcessTypeId(2L);
        template.setProcessDefinitionPath(PATH);
        template.setTemplateId(id);
        return template;
    }

    private ProcessTemplatePublication publication(Long templateId) {
        ProcessTemplatePublication publication = new ProcessTemplatePublication();
        publication.setProcessTemplateId(templateId);
        publication.setArtifactPath(PATH);
        publication.setArtifactSha256(SHA);
        publication.setProcessDefinitionKey(KEY);
        publication.setDeploymentId("dep-1");
        publication.setProcessDefinitionId("def-1");
        return publication;
    }

    private ProcessTemplateDef def(Long id, String purpose, Long currentVersionId) {
        ProcessTemplateDef def = new ProcessTemplateDef();
        def.setId(id);
        def.setPurpose(purpose);
        def.setEnabled(1);
        def.setCurrentVersionId(currentVersionId);
        return def;
    }
}
