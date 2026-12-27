package com.lautung.lingshu.oa.expense.application;

import com.lautung.lingshu.oa.expense.repository.ExpenseUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimStatus;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.process.business.BusinessApprovalStarter;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 报销单生命周期 module 终态回写单测（#502）：settle 必须在事务内首条 DB 查询就锁定读单头，
 * 并在 CAS 0 行后用锁定当前读重判终态，避免 InnoDB REPEATABLE READ 下普通读停在旧 Read View
 * 时把并发同值回调误报为冲突。形状对齐 {@code HrDocumentLifecycleTest}。
 */
class ExpenseDocumentLifecycleTest {

    private static final long CLAIM_ID = 10L;

    private static final long APPLICANT_ID = 2L;

    private final BusinessApprovalStarter approvalStarter = mock(BusinessApprovalStarter.class);

    private final BusinessApprovalReader approvalReader = mock(BusinessApprovalReader.class);

    private final ExpenseUserRepository userRepository = mock(ExpenseUserRepository.class);

    private final PlatformTransactionManager transactionManager =
            mock(PlatformTransactionManager.class);

    private final ExpenseSubmitter submitter = mock(ExpenseSubmitter.class);

    private final ExpenseDocumentLifecycle lifecycle = new ExpenseDocumentLifecycle(
            approvalStarter, approvalReader, userRepository, transactionManager);

    @Test
    void settleSameTerminalStatusIsNoOpAfterLockingRead() {
        when(submitter.loadForUpdate(CLAIM_ID)).thenReturn(snapshot(ExpenseClaimStatus.APPROVED));

        lifecycle.settle(submitter, CLAIM_ID, BusinessApprovalOutcome.APPROVED);

        verify(submitter, times(1)).loadForUpdate(CLAIM_ID);
        verify(submitter, never()).load(any());
        verify(submitter, never()).casMarkTerminal(any(), any(), any());
        verifyNoInteractions(approvalStarter, approvalReader, userRepository, transactionManager);
    }

    @Test
    void settleNonSubmittedDifferentTerminalIsConflictAfterLockingRead() {
        when(submitter.loadForUpdate(CLAIM_ID)).thenReturn(snapshot(ExpenseClaimStatus.DRAFT));

        BusinessException conflict = assertThrows(BusinessException.class,
                () -> lifecycle.settle(submitter, CLAIM_ID, BusinessApprovalOutcome.APPROVED));

        assertEquals(201, conflict.getCode());
        assertEquals("报销单终态冲突", conflict.getMessage());
        verify(submitter).loadForUpdate(CLAIM_ID);
        verify(submitter, never()).load(any());
        verify(submitter, never()).casMarkTerminal(any(), any(), any());
    }

    @Test
    void settleWritesTerminalStatusThroughCasWhenSubmitted() {
        when(submitter.loadForUpdate(CLAIM_ID)).thenReturn(snapshot(ExpenseClaimStatus.SUBMITTED));
        when(submitter.casMarkTerminal(eq(CLAIM_ID), eq(ExpenseClaimStatus.APPROVED), any(Date.class)))
                .thenReturn(1);

        lifecycle.settle(submitter, CLAIM_ID, BusinessApprovalOutcome.APPROVED);

        verify(submitter).loadForUpdate(CLAIM_ID);
        verify(submitter).casMarkTerminal(eq(CLAIM_ID), eq(ExpenseClaimStatus.APPROVED), any(Date.class));
        verify(submitter, never()).load(any());
        verifyNoInteractions(approvalStarter, approvalReader, userRepository, transactionManager);
    }

    @Test
    void settleCasZeroRereadsWithLockingCurrentReadAndAcceptsWinningSameTerminal() {
        when(submitter.loadForUpdate(CLAIM_ID))
                .thenReturn(snapshot(ExpenseClaimStatus.SUBMITTED))
                .thenReturn(snapshot(ExpenseClaimStatus.APPROVED));
        when(submitter.casMarkTerminal(eq(CLAIM_ID), eq(ExpenseClaimStatus.APPROVED), any(Date.class)))
                .thenReturn(0);
        // 模拟 InnoDB REPEATABLE READ：普通 load 仍停在旧 Read View（SUBMITTED）。
        when(submitter.load(CLAIM_ID)).thenReturn(snapshot(ExpenseClaimStatus.SUBMITTED));

        lifecycle.settle(submitter, CLAIM_ID, BusinessApprovalOutcome.APPROVED);

        verify(submitter, times(2)).loadForUpdate(CLAIM_ID);
        verify(submitter, never()).load(any());
    }

    @Test
    void settleCasZeroRereadWithDifferentTerminalIsConflict() {
        when(submitter.loadForUpdate(CLAIM_ID))
                .thenReturn(snapshot(ExpenseClaimStatus.SUBMITTED))
                .thenReturn(snapshot(ExpenseClaimStatus.REJECTED));
        when(submitter.casMarkTerminal(eq(CLAIM_ID), eq(ExpenseClaimStatus.APPROVED), any(Date.class)))
                .thenReturn(0);

        BusinessException conflict = assertThrows(BusinessException.class,
                () -> lifecycle.settle(submitter, CLAIM_ID, BusinessApprovalOutcome.APPROVED));

        assertEquals(201, conflict.getCode());
        assertEquals("报销单终态冲突", conflict.getMessage());
        verify(submitter, times(2)).loadForUpdate(CLAIM_ID);
        verify(submitter, never()).load(any());
    }

    @Test
    void settleMissingDocumentOnFirstLockingReadIsNotExist() {
        when(submitter.loadForUpdate(CLAIM_ID)).thenReturn(null);

        BusinessException missing = assertThrows(BusinessException.class,
                () -> lifecycle.settle(submitter, CLAIM_ID, BusinessApprovalOutcome.APPROVED));

        assertEquals(201, missing.getCode());
        assertEquals("报销单不存在", missing.getMessage());
        verify(submitter).loadForUpdate(CLAIM_ID);
        verify(submitter, never()).load(any());
    }

    @Test
    void settleMissingDocumentOnCasZeroRereadIsConflict() {
        when(submitter.loadForUpdate(CLAIM_ID))
                .thenReturn(snapshot(ExpenseClaimStatus.SUBMITTED))
                .thenReturn(null);
        when(submitter.casMarkTerminal(eq(CLAIM_ID), eq(ExpenseClaimStatus.APPROVED), any(Date.class)))
                .thenReturn(0);

        BusinessException conflict = assertThrows(BusinessException.class,
                () -> lifecycle.settle(submitter, CLAIM_ID, BusinessApprovalOutcome.APPROVED));

        assertEquals(201, conflict.getCode());
        assertEquals("报销单终态冲突", conflict.getMessage());
        verify(submitter, times(2)).loadForUpdate(CLAIM_ID);
        verify(submitter, never()).load(any());
    }

    @Test
    void settleValidatesRequiredParametersBeforeAnyRead() {
        BusinessException missingId = assertThrows(BusinessException.class,
                () -> lifecycle.settle(submitter, null, BusinessApprovalOutcome.APPROVED));
        assertEquals(201, missingId.getCode());
        assertEquals("报销单终态回写参数不完整", missingId.getMessage());

        BusinessException missingOutcome = assertThrows(BusinessException.class,
                () -> lifecycle.settle(submitter, CLAIM_ID, null));
        assertEquals(201, missingOutcome.getCode());
        assertEquals("报销单终态回写参数不完整", missingOutcome.getMessage());

        verifyNoInteractions(submitter);
    }

    private static ExpenseSubmitSnapshot snapshot(ExpenseClaimStatus status) {
        ExpenseClaim claim = new ExpenseClaim();
        claim.setId(CLAIM_ID);
        claim.setApplicantId(APPLICANT_ID);
        claim.setStatus(status.code());
        return new ExpenseSubmitSnapshot(claim, CLAIM_ID, APPLICANT_ID, status);
    }
}
