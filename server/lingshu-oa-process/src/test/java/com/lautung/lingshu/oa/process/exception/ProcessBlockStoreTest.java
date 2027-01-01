package com.lautung.lingshu.oa.process.exception;

import com.lautung.lingshu.oa.model.process.ProcessException;
import com.lautung.lingshu.oa.process.repository.OaProcessExceptionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 评审 5107757277：OPEN 阻断并发写入由唯一约束兜底，冲突后锁定读已有行并更新原因。 */
class ProcessBlockStoreTest {

    private static PlatformTransactionManager transactionManager() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(mock(TransactionStatus.class));
        return manager;
    }

    @Test
    void duplicateOpenInsertUpdatesConcurrentWinnerRow() {
        OaProcessExceptionRepository repository = mock(OaProcessExceptionRepository.class);
        ProcessBlockStore store = new ProcessBlockStore(repository, transactionManager());

        ProcessException candidate = candidate("新原因");
        ProcessException winner = candidate("旧原因");
        winner.setId(88L);
        when(repository.findOpenBlocked(7L, 2L, 10L, "MIDWAY", "node_2"))
                .thenReturn(Optional.empty());
        when(repository.save(any(ProcessException.class)))
                .thenThrow(new DuplicateKeyException("uk_oa_process_exception_open"));
        when(repository.findOpenBlockedForUpdate(7L, 2L, 10L, "MIDWAY", "node_2"))
                .thenReturn(Optional.of(winner));

        store.saveOrUpdateOpen(candidate);

        assertEquals("新原因", winner.getReason());
        assertEquals("节点名", winner.getNodeName());
        verify(repository).updateById(winner);
    }

    @Test
    void nonDuplicateIntegrityFailurePropagatesInsteadOfBeingSwallowed() {
        OaProcessExceptionRepository repository = mock(OaProcessExceptionRepository.class);
        ProcessBlockStore store = new ProcessBlockStore(repository, transactionManager());
        ProcessException candidate = candidate("新原因");
        when(repository.findOpenBlocked(7L, 2L, 10L, "MIDWAY", "node_2"))
                .thenReturn(Optional.empty());
        when(repository.save(any(ProcessException.class)))
                .thenThrow(new DataIntegrityViolationException("data too long"));

        org.junit.jupiter.api.Assertions.assertThrows(DataIntegrityViolationException.class,
                () -> store.saveOrUpdateOpen(candidate));
        verify(repository, never()).findOpenBlockedForUpdate(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void existingOpenRowIsUpdatedWithoutTryingInsert() {
        OaProcessExceptionRepository repository = mock(OaProcessExceptionRepository.class);
        ProcessBlockStore store = new ProcessBlockStore(repository, transactionManager());
        ProcessException candidate = candidate("新原因");
        ProcessException existing = candidate("旧原因");
        existing.setId(5L);
        when(repository.findOpenBlocked(7L, 2L, 10L, "MIDWAY", "node_2"))
                .thenReturn(Optional.of(existing));

        store.saveOrUpdateOpen(candidate);

        assertEquals("新原因", existing.getReason());
        verify(repository, never()).save(any(ProcessException.class));
        verify(repository).updateById(existing);
    }

    private static ProcessException candidate(String reason) {
        ProcessException row = new ProcessException();
        row.setProcessId(7L);
        row.setApplicantId(2L);
        row.setProcessTemplateId(10L);
        row.setPhase("MIDWAY");
        row.setNodeId("node_2");
        row.setNodeName("节点名");
        row.setReason(reason);
        row.setStatus("OPEN");
        return row;
    }
}
