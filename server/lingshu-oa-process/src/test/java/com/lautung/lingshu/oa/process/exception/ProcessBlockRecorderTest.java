package com.lautung.lingshu.oa.process.exception;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessException;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.repository.OaProcessExceptionRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 评审 OCR2 S6：阻断留痕写入异常不得冒出覆盖调用方的原始 201 业务失败。 */
class ProcessBlockRecorderTest {

    @Test
    void storeFailureDoesNotMaskOriginalApprovalFailure() {
        OaProcessRepository processRepository = mock(OaProcessRepository.class);
        OaProcessExceptionRepository exceptionRepository = mock(OaProcessExceptionRepository.class);
        ProcessBlockStore blockStore = mock(ProcessBlockStore.class);
        ProcessBlockRecorder recorder = new ProcessBlockRecorder(
                processRepository, exceptionRepository, blockStore);
        Process process = new Process();
        process.setId(7L);
        process.setUserId(2L);
        process.setProcessTemplateId(10L);
        when(processRepository.getById(7L)).thenReturn(process);
        doThrow(new RuntimeException("db down")).when(blockStore).saveOrUpdateOpen(any(ProcessException.class));
        ApproverSidecar.SidecarRule rule = ApproverSidecar.SidecarRule.builder(
                "node_1", "USER", 3L, 1).nodeName("财务审批").build();

        assertDoesNotThrow(() -> recorder.recordBlocked(7L, rule, new BusinessException(201, "审批人无法解析")));
        verify(blockStore).saveOrUpdateOpen(any(ProcessException.class));
    }
}
