package com.lautung.lingshu.oa.process.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessApproverRule;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.repository.OaProcessApproverRuleRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import com.lautung.lingshu.oa.vo.process.ApproverRuleRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OaProcessApproverRuleServiceImplTest {

    private static final String PATH = "processes/sha256/abc.zip";
    private static final String KEY = "approverRuleFlow";

    private final OaProcessApproverRuleRepository ruleRepository =
            mock(OaProcessApproverRuleRepository.class);
    private final OaProcessTemplateRepository templateRepository =
            mock(OaProcessTemplateRepository.class);
    private final ProcessDefinitionStorage storage = mock(ProcessDefinitionStorage.class);
    private final ProcessOrgReadRepository orgReadRepository = mock(ProcessOrgReadRepository.class);
    private final com.lautung.lingshu.oa.process.repository.OaProcessTemplatePublishScheduleRepository
            publishScheduleRepository = mock(
                    com.lautung.lingshu.oa.process.repository.OaProcessTemplatePublishScheduleRepository.class);

    private OaProcessApproverRuleServiceImpl service;

    @BeforeEach
    void createService() throws IOException {
        service = new OaProcessApproverRuleServiceImpl(
                ruleRepository, templateRepository, storage, orgReadRepository, publishScheduleRepository);
        when(storage.open(PATH)).thenReturn(new ByteArrayInputStream(flowZip()));
        when(orgReadRepository.countAliveRole(821L)).thenReturn(1);
    }

    @Test
    void replaceRulesReplacesRulesOnAnUnpublishedTemplate() {
        ProcessTemplate template = new ProcessTemplate();
        template.setId(1L);
        template.setStatus(ApprovalTemplateSupport.未发布);
        template.setProcessDefinitionKey(KEY);
        template.setProcessDefinitionPath(PATH);
        when(templateRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(template));

        service.replaceRules(1L, List.of(ruleRequest("first", "ROLE", 821L)));

        // 可观察结果：旧规则整体清空，再写入一条与请求形状一致的新规则；
        // 行锁的并发语义由 ApproverRuleContractTest 的并发合同证明，单测不钉调用顺序。
        ArgumentCaptor<ProcessApproverRule> saved = ArgumentCaptor.forClass(ProcessApproverRule.class);
        verify(ruleRepository).deleteByTemplateId(1L);
        verify(ruleRepository).save(saved.capture());
        assertEquals(1L, saved.getValue().getProcessTemplateId());
        assertEquals("first", saved.getValue().getTaskDefinitionKey());
        assertEquals("ROLE", saved.getValue().getSourceType());
        assertEquals(821L, saved.getValue().getTargetId());
    }

    @Test
    void replaceRulesRejectsNullElementsBeforeAnyDatabaseWork() {
        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.replaceRules(1L, Arrays.asList(ruleRequest("first", "DEPT_LEADER", null), null)));

        assertEquals(201, failure.getCode());
        assertEquals("审批节点配置不能为空", failure.getMessage());
        verifyNoInteractions(templateRepository, ruleRepository);
    }

    @Test
    void replaceRulesAcceptsUserSourceOnlyWhenTargetEnabled() throws IOException {
        ProcessTemplate template = new ProcessTemplate();
        template.setId(1L);
        template.setStatus(ApprovalTemplateSupport.未发布);
        template.setProcessDefinitionKey(KEY);
        template.setProcessDefinitionPath(PATH);
        when(templateRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(template));
        when(storage.open(PATH)).thenAnswer(invocation -> new ByteArrayInputStream(flowZip()));
        when(orgReadRepository.findEnabledUsernameById(3L)).thenReturn(Optional.of("zhangsan"));

        service.replaceRules(1L, List.of(ruleRequest("first", "USER", 3L)));
        verify(ruleRepository).save(org.mockito.ArgumentMatchers.argThat(rule ->
                "USER".equals(rule.getSourceType()) && Long.valueOf(3L).equals(rule.getTargetId())));

        when(orgReadRepository.findEnabledUsernameById(4L)).thenReturn(Optional.empty());
        BusinessException disabled = assertThrows(BusinessException.class,
                () -> service.replaceRules(1L, List.of(ruleRequest("first", "USER", 4L))));
        assertEquals("审批节点[一审]的指定人员不存在或已停用", disabled.getMessage());
    }

    @Test
    void validateSelfApprovalTargetsChecksTransferUserEnabled() {
        com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.Definition definition =
                com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.parseForSaveModel("""
                        {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"部门审批",
                          "approver":{"sourceType":"DEPT_LEADER"},
                          "selfApproval":{"mode":"TRANSFER","transferUser":4}}]}
                        """);
        when(orgReadRepository.findEnabledUsernameById(4L)).thenReturn(Optional.empty());
        BusinessException missing = assertThrows(BusinessException.class,
                () -> service.validateSelfApprovalTargets(definition));
        assertEquals("审批节点[部门审批]的转交人不存在或已停用", missing.getMessage());

        when(orgReadRepository.findEnabledUsernameById(4L)).thenReturn(Optional.of("lisi"));
        service.validateSelfApprovalTargets(definition);
    }

    @Test
    void validateForPublishRejectsFlowsWithoutAnyUserTask() {
        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.validateForPublish(List.of(), List.of()));

        assertEquals(201, failure.getCode());
        assertEquals("流程 zip 里没有任何 userTask 节点，无法发布", failure.getMessage());
    }

    private static ApproverRuleRequest ruleRequest(String key, String sourceType, Long targetId) {
        ApproverRuleRequest request = new ApproverRuleRequest();
        request.setTaskDefinitionKey(key);
        request.setSourceType(sourceType);
        request.setTargetId(targetId);
        return request;
    }

    private static byte[] flowZip() throws IOException {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="approverRuleFlow" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="first" name="一审"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="flow1" sourceRef="start" targetRef="first"/>
                    <sequenceFlow id="flow2" sourceRef="first" targetRef="end"/>
                  </process>
                </definitions>
                """;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("flow.bpmn20.xml"));
            zip.write(bpmn.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}
