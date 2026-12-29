package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.demo.repository.DemoApprovalRepository;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DemoApprovalPublisherTest {

    private static final Long TEMPLATE_ID = 3L;

    @TempDir
    Path directory;

    private final ApprovalTemplate templateService = mock(ApprovalTemplate.class);
    private final DemoApprovalRepository approvalRepository = mock(DemoApprovalRepository.class);

    private ProcessDefinitionStorage storage;
    private DemoApprovalPublisher publisher;

    @BeforeEach
    void createPublisher() {
        storage = new ProcessDefinitionStorage(directory);
        publisher = new DemoApprovalPublisher(templateService, storage, approvalRepository);
    }

    @Test
    void publishesUnpublishedDemoTemplateWithClasspathArtifact() throws IOException {
        ProcessTemplate unpublished = template(ApprovalTemplateSupport.未发布, null);
        ProcessTemplate published = template(ApprovalTemplateSupport.已发布, true);
        whenTemplateIds(TEMPLATE_ID);
        when(templateService.read(TEMPLATE_ID)).thenReturn(unpublished);
        when(templateService.canWrite(TEMPLATE_ID)).thenReturn(true);
        when(templateService.findUniquePublishedByProcessDefinitionKey("demoApproval")).thenReturn(published);

        ProcessTemplate result = publisher.ensurePublished();

        assertSame(published, result);
        ArgumentCaptor<ProcessTemplate> saved = ArgumentCaptor.forClass(ProcessTemplate.class);
        verify(templateService).saveUnpublished(saved.capture());
        String artifactPath = saved.getValue().getProcessDefinitionPath();
        assertEquals("demoApproval", saved.getValue().getProcessDefinitionKey());
        assertTrue(artifactPath.startsWith("processes/sha256/"));
        assertEquals(artifactPath, "processes/sha256/" + storage.sha256(artifactPath) + ".zip");
        verify(templateService).publish(TEMPLATE_ID, 0);
        assertTrue(demoBpmnEntry(artifactPath).contains("id=\"demoApproval\""));
    }

    @Test
    void restartAfterPublishOnlyReadsAndNeverRepublishes() {
        ProcessTemplate unpublished = template(ApprovalTemplateSupport.未发布, null);
        ProcessTemplate published = template(ApprovalTemplateSupport.已发布, true);
        whenTemplateIds(TEMPLATE_ID);
        when(templateService.read(TEMPLATE_ID)).thenReturn(unpublished, published);
        when(templateService.canWrite(TEMPLATE_ID)).thenReturn(true, false);
        when(templateService.findUniquePublishedByProcessDefinitionKey("demoApproval")).thenReturn(published);

        assertSame(published, publisher.ensurePublished());
        assertSame(published, publisher.ensurePublished());

        verify(templateService).saveUnpublished(any(ProcessTemplate.class));
        verify(templateService).publish(TEMPLATE_ID, 0);
    }

    @Test
    void skipsWhenPublishedTemplateHasNoUsableArtifact() {
        ProcessTemplate published = template(ApprovalTemplateSupport.已发布, false);
        whenTemplateIds(TEMPLATE_ID);
        when(templateService.read(TEMPLATE_ID)).thenReturn(published);
        when(templateService.canWrite(TEMPLATE_ID)).thenReturn(false);
        when(templateService.findUniquePublishedByProcessDefinitionKey("demoApproval")).thenReturn(published);

        assertNull(publisher.ensurePublished());

        verify(templateService, never()).saveUnpublished(any(ProcessTemplate.class));
        verify(templateService, never()).publish(any(), any());
    }

    @Test
    void skipsWhenDemoTemplateIsMissingOrAmbiguous() {
        whenTemplateIds();

        assertNull(publisher.ensurePublished());
        verify(templateService, never()).read(any());

        whenTemplateIds(2L, 3L);
        assertNull(publisher.ensurePublished());
        verify(templateService, never()).publish(any(), any());
    }

    @Test
    void skipsWhenDemoTemplateDisappearedBetweenLookupAndRead() {
        whenTemplateIds(TEMPLATE_ID);
        when(templateService.read(TEMPLATE_ID)).thenReturn(null);

        assertNull(publisher.ensurePublished());

        verify(templateService, never()).publish(any(), any());
    }

    @Test
    void skipsWhenPublishLeavesNoUniquePublishedTemplate() {
        ProcessTemplate unpublished = template(ApprovalTemplateSupport.未发布, null);
        whenTemplateIds(TEMPLATE_ID);
        when(templateService.read(TEMPLATE_ID)).thenReturn(unpublished);
        when(templateService.canWrite(TEMPLATE_ID)).thenReturn(true);
        when(templateService.findUniquePublishedByProcessDefinitionKey("demoApproval")).thenReturn(null);

        assertNull(publisher.ensurePublished());

        verify(templateService).publish(TEMPLATE_ID, 0);
    }

    @Test
    void publishesAttendanceTemplatesWithTheirOwnClasspathArtifacts() throws IOException {
        ProcessTemplate leave = template(ApprovalTemplateSupport.未发布, null);
        ProcessTemplate overtime = template(ApprovalTemplateSupport.未发布, null);
        ProcessTemplate published = template(ApprovalTemplateSupport.已发布, true);
        whenTemplateIds(TEMPLATE_ID);
        when(templateService.read(TEMPLATE_ID)).thenReturn(leave, overtime);
        when(templateService.canWrite(TEMPLATE_ID)).thenReturn(true);
        when(templateService.findUniquePublishedByProcessDefinitionKey(anyString()))
                .thenReturn(published);

        publisher.ensureAttendancePublished();

        ArgumentCaptor<ProcessTemplate> saved = ArgumentCaptor.forClass(ProcessTemplate.class);
        verify(templateService, times(2)).saveUnpublished(saved.capture());
        verify(templateService, times(2)).publish(TEMPLATE_ID, 0);
        assertEquals(
                List.of("attendanceLeave", "attendanceOvertime"),
                saved.getAllValues().stream().map(ProcessTemplate::getProcessDefinitionKey).toList());
        for (ProcessTemplate template : saved.getAllValues()) {
            String artifactPath = template.getProcessDefinitionPath();
            assertTrue(artifactPath.startsWith("processes/sha256/"));
            assertEquals(artifactPath, "processes/sha256/" + storage.sha256(artifactPath) + ".zip");
            String bpmn = zipEntry(artifactPath);
            assertTrue(bpmn.contains("id=\"" + template.getProcessDefinitionKey() + "\""));
            assertTrue(bpmn.contains("id=\"deptLeaderReview\""));
        }
    }

    @Test
    void attendancePublishingKeepsGoingWhenOneTemplateIsMissing() throws IOException {
        whenTemplateIds();
        publisher.ensureAttendancePublished();
        verify(templateService, never()).publish(any(), any());
    }

    @Test
    void publishesHrTemplatesWithTheirOwnClasspathArtifacts() throws IOException {
        ProcessTemplate transfer = template(ApprovalTemplateSupport.未发布, null);
        ProcessTemplate resign = template(ApprovalTemplateSupport.未发布, null);
        ProcessTemplate published = template(ApprovalTemplateSupport.已发布, true);
        whenTemplateIds(TEMPLATE_ID);
        when(templateService.read(TEMPLATE_ID)).thenReturn(transfer, resign);
        when(templateService.canWrite(TEMPLATE_ID)).thenReturn(true);
        when(templateService.findUniquePublishedByProcessDefinitionKey(anyString()))
                .thenReturn(published);

        publisher.ensureHrPublished();

        ArgumentCaptor<ProcessTemplate> saved = ArgumentCaptor.forClass(ProcessTemplate.class);
        verify(templateService, times(2)).saveUnpublished(saved.capture());
        verify(templateService, times(2)).publish(TEMPLATE_ID, 0);
        assertEquals(
                List.of("hrTransfer", "hrResign"),
                saved.getAllValues().stream().map(ProcessTemplate::getProcessDefinitionKey).toList());
        for (ProcessTemplate template : saved.getAllValues()) {
            String artifactPath = template.getProcessDefinitionPath();
            assertTrue(artifactPath.startsWith("processes/sha256/"));
            assertEquals(artifactPath, "processes/sha256/" + storage.sha256(artifactPath) + ".zip");
            String bpmn = zipEntry(artifactPath);
            assertTrue(bpmn.contains("id=\"" + template.getProcessDefinitionKey() + "\""));
            assertTrue(bpmn.contains("id=\"deptLeaderReview\""));
        }
    }

    @Test
    void hrPublishingKeepsGoingWhenOneTemplateIsMissing() throws IOException {
        whenTemplateIds();
        publisher.ensureHrPublished();
        verify(templateService, never()).publish(any(), any());
    }

    @Test
    void attendancePublishingContinuesWhenFirstTemplateThrowsRuntimeException() {
        ProcessTemplate overtime = template(ApprovalTemplateSupport.未发布, null);
        overtime.setId(4L);
        ProcessTemplate published = template(ApprovalTemplateSupport.已发布, true);
        when(approvalRepository.findProcessTemplateIdsByDefinitionKey("attendanceLeave"))
                .thenReturn(List.of(TEMPLATE_ID));
        when(approvalRepository.findProcessTemplateIdsByDefinitionKey("attendanceOvertime"))
                .thenReturn(List.of(4L));
        when(templateService.read(TEMPLATE_ID)).thenThrow(new IllegalStateException("请假模板损坏"));
        when(templateService.read(4L)).thenReturn(overtime);
        when(templateService.canWrite(4L)).thenReturn(true);
        when(templateService.findUniquePublishedByProcessDefinitionKey("attendanceOvertime"))
                .thenReturn(published);

        assertDoesNotThrow(() -> publisher.ensureAttendancePublished());

        verify(templateService).saveUnpublished(overtime);
        verify(templateService).publish(4L, 0);
    }

    @Test
    void hrPublishingContinuesWhenFirstTemplatePublishThrowsRuntimeException() {
        ProcessTemplate transfer = template(ApprovalTemplateSupport.未发布, null);
        ProcessTemplate resign = template(ApprovalTemplateSupport.未发布, null);
        resign.setId(5L);
        ProcessTemplate published = template(ApprovalTemplateSupport.已发布, true);
        when(approvalRepository.findProcessTemplateIdsByDefinitionKey("hrTransfer"))
                .thenReturn(List.of(TEMPLATE_ID));
        when(approvalRepository.findProcessTemplateIdsByDefinitionKey("hrResign"))
                .thenReturn(List.of(5L));
        when(templateService.read(TEMPLATE_ID)).thenReturn(transfer);
        when(templateService.read(5L)).thenReturn(resign);
        when(templateService.canWrite(TEMPLATE_ID)).thenReturn(true);
        when(templateService.canWrite(5L)).thenReturn(true);
        doThrow(new IllegalStateException("部署失败")).when(templateService).publish(TEMPLATE_ID, 0);
        when(templateService.findUniquePublishedByProcessDefinitionKey("hrResign"))
                .thenReturn(published);

        assertDoesNotThrow(() -> publisher.ensureHrPublished());

        verify(templateService).publish(5L, 0);
    }

    @Test
    void singleTemplateEnsureMethodsReturnOrContinueOnRuntimeException() {
        ProcessTemplate draft = template(ApprovalTemplateSupport.未发布, null);
        whenTemplateIds(TEMPLATE_ID);
        when(templateService.read(TEMPLATE_ID)).thenReturn(draft);
        when(templateService.canWrite(TEMPLATE_ID)).thenReturn(true);
        doThrow(new IllegalStateException("发布异常")).when(templateService).publish(TEMPLATE_ID, 0);

        assertNull(publisher.ensurePublished());
        assertDoesNotThrow(() -> publisher.ensureExpensePublished());
        assertDoesNotThrow(() -> publisher.ensureSchedulePublished());
    }

    private void whenTemplateIds(Long... ids) {
        when(approvalRepository.findProcessTemplateIdsByDefinitionKey(anyString()))
                .thenReturn(List.of(ids));
    }

    private String demoBpmnEntry(String artifactPath) throws IOException {
        try (ZipInputStream zip = openZip(artifactPath)) {
            ZipEntry entry = zip.getNextEntry();
            assertNotNull(entry);
            assertEquals("demo-approval.bpmn20.xml", entry.getName());
            String content = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
            assertFalse(content.isBlank());
            return content;
        }
    }

    private String zipEntry(String artifactPath) throws IOException {
        try (ZipInputStream zip = openZip(artifactPath)) {
            ZipEntry entry = zip.getNextEntry();
            assertNotNull(entry);
            return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private ZipInputStream openZip(String artifactPath) throws IOException {
        byte[] archive = Files.readAllBytes(storage.resolve(artifactPath));
        return new ZipInputStream(new java.io.ByteArrayInputStream(archive));
    }

    private static ProcessTemplate template(int status, Boolean availableForInitiation) {
        ProcessTemplate template = new ProcessTemplate();
        template.setId(TEMPLATE_ID);
        template.setStatus(status);
        template.setAvailableForInitiation(availableForInitiation);
        template.setRevision(0);
        return template;
    }
}
