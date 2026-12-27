package com.lautung.lingshu.oa.expense.application;

import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimItemRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseInvoiceRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimStatus;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 报销单提交适配器端口单测（#502）：{@code loadForUpdate} 必须走单头行锁
 * （{@code lockByIdForUpdate}）而不是普通读，既有提交锁定读路径保持不变。
 */
class ExpenseClaimSubmitterTest {

    private final ExpenseClaimRepository claimRepository = mock(ExpenseClaimRepository.class);

    private final ExpenseClaimSubmitter submitter = new ExpenseClaimSubmitter(
            claimRepository,
            mock(ExpenseClaimItemRepository.class),
            mock(ExpenseInvoiceRepository.class),
            mock(ExpenseUserRepository.class),
            mock(SysDictService.class),
            mock(AttachmentService.class));

    @Test
    void loadForUpdateUsesLockingReadAndMapsStatus() {
        when(claimRepository.lockByIdForUpdate(7L))
                .thenReturn(Optional.of(claim(7L, 2L, ExpenseClaimStatus.SUBMITTED)));

        ExpenseSubmitSnapshot snapshot = submitter.loadForUpdate(7L);

        assertNotNull(snapshot);
        assertEquals(7L, snapshot.id());
        assertEquals(2L, snapshot.applicantId());
        assertEquals(ExpenseClaimStatus.SUBMITTED, snapshot.status());
        verify(claimRepository).lockByIdForUpdate(7L);
        verify(claimRepository, never()).getById(any());
    }

    @Test
    void loadForUpdateReturnsNullForNullIdOrMissingRowWithoutPlainRead() {
        when(claimRepository.lockByIdForUpdate(99L)).thenReturn(Optional.empty());

        assertNull(submitter.loadForUpdate(null));
        assertNull(submitter.loadForUpdate(99L));

        verify(claimRepository).lockByIdForUpdate(99L);
        verifyNoMoreInteractions(claimRepository);
    }

    @Test
    void lockOwnForSubmitStillUsesLockingReadAndRejectsOtherApplicant() {
        when(claimRepository.lockByIdForUpdate(7L))
                .thenReturn(Optional.of(claim(7L, 2L, ExpenseClaimStatus.DRAFT)));

        ExpenseSubmitSnapshot snapshot = submitter.lockOwnForSubmit(2L, 7L);
        assertEquals(7L, snapshot.id());
        assertEquals(ExpenseClaimStatus.DRAFT, snapshot.status());

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> submitter.lockOwnForSubmit(3L, 7L));
        assertEquals(201, rejected.getCode());
        assertEquals("报销单不存在", rejected.getMessage());
        verify(claimRepository, times(2)).lockByIdForUpdate(7L);
        verify(claimRepository, never()).getById(any());
    }

    private static ExpenseClaim claim(long id, long applicantId, ExpenseClaimStatus status) {
        ExpenseClaim claim = new ExpenseClaim();
        claim.setId(id);
        claim.setApplicantId(applicantId);
        claim.setStatus(status.code());
        return claim;
    }
}
