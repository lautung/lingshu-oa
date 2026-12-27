package com.lautung.lingshu.oa.expense.service.impl;

import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseLedgerRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseUserRepository;
import com.lautung.lingshu.oa.expense.service.ExpenseClaimService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimVo;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.Date;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 报销台账付款登记/撤销单测（#502）：两条写路径都必须以单头行锁作为事务内首条 DB 查询，
 * 并在 CAS 0 行后用锁定当前读重判同状态（幂等 no-op）或异态（201 冲突）。先普通读会定格
 * InnoDB REPEATABLE READ 读视图，导致 CAS 0 行后的重读与返回详情看到旧 payStatus。
 */
class ExpenseLedgerServiceImplTest {

    private final ExpenseLedgerRepository ledgerRepository = mock(ExpenseLedgerRepository.class);

    private final ExpenseClaimRepository claimRepository = mock(ExpenseClaimRepository.class);

    private final ExpenseUserRepository userRepository = mock(ExpenseUserRepository.class);

    private final ExpenseClaimService claimService = mock(ExpenseClaimService.class);

    private final SysDictService dictService = mock(SysDictService.class);

    private final ExpenseLedgerServiceImpl service = new ExpenseLedgerServiceImpl(
            ledgerRepository, claimRepository, userRepository, claimService, dictService);

    private final DataScope allScope = DataScope.unrestricted();

    @Test
    void payLocksClaimFirstThenMarksPaidAndReturnsDetail() {
        long id = 10L;
        long operator = 99L;
        when(claimRepository.lockByIdForUpdate(id))
                .thenReturn(Optional.of(claim(id, 2L, 100L, 2, 0)));
        when(claimRepository.markPaid(eq(id), eq(operator), any(Date.class))).thenReturn(1);
        ExpenseClaimVo detail = vo(1);
        when(claimService.detail(2L, id)).thenReturn(detail);

        ExpenseClaimVo result = service.pay(id, operator, allScope);

        assertSame(detail, result);
        InOrder order = inOrder(claimRepository, claimService);
        order.verify(claimRepository).lockByIdForUpdate(id);
        order.verify(claimRepository).markPaid(eq(id), eq(operator), any(Date.class));
        order.verify(claimService).detail(2L, id);
        verify(claimRepository, never()).getById(any());
    }

    @Test
    void payRepeatOnAlreadyPaidClaimIsIdempotentWithLockedReread() {
        long id = 10L;
        long operator = 99L;
        ExpenseClaim paid = claim(id, 2L, 100L, 2, 1);
        when(claimRepository.lockByIdForUpdate(id))
                .thenReturn(Optional.of(paid), Optional.of(paid));
        when(claimRepository.markPaid(eq(id), eq(operator), any(Date.class))).thenReturn(0);
        ExpenseClaimVo detail = vo(1);
        when(claimService.detail(2L, id)).thenReturn(detail);

        ExpenseClaimVo result = service.pay(id, operator, allScope);

        assertSame(detail, result);
        assertEquals(1, result.getPayStatus());
        verify(claimRepository, times(2)).lockByIdForUpdate(id);
        verify(claimRepository, never()).getById(any());
    }

    @Test
    void payCasZeroRereadWithDifferentStateIsConflict() {
        long id = 10L;
        long operator = 99L;
        ExpenseClaim unlocked = claim(id, 2L, 100L, 2, 0);
        when(claimRepository.lockByIdForUpdate(id))
                .thenReturn(Optional.of(unlocked), Optional.of(unlocked));
        when(claimRepository.markPaid(eq(id), eq(operator), any(Date.class))).thenReturn(0);

        BusinessException conflict = assertThrows(BusinessException.class,
                () -> service.pay(id, operator, allScope));

        assertEquals(201, conflict.getCode());
        assertEquals("单据状态已变化，请刷新后重试", conflict.getMessage());
        verify(claimRepository, times(2)).lockByIdForUpdate(id);
        verify(claimRepository, never()).getById(any());
        verify(claimService, never()).detail(any(), any());
    }

    @Test
    void payRejectsNonApprovedClaimBeforeUpdating() {
        long id = 10L;
        when(claimRepository.lockByIdForUpdate(id))
                .thenReturn(Optional.of(claim(id, 2L, 100L, 1, 0)));

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.pay(id, 99L, allScope));

        assertEquals(201, rejection.getCode());
        assertEquals("只有已通过的报销单可以登记付款", rejection.getMessage());
        verify(claimRepository, never()).markPaid(any(), any(), any());
        verify(claimService, never()).detail(any(), any());
    }

    @Test
    void unpayLocksClaimFirstThenClearsPaidAndReturnsDetail() {
        long id = 10L;
        when(claimRepository.lockByIdForUpdate(id))
                .thenReturn(Optional.of(claim(id, 2L, 100L, 2, 1)));
        when(claimRepository.clearPaid(id)).thenReturn(1);
        ExpenseClaimVo detail = vo(0);
        when(claimService.detail(2L, id)).thenReturn(detail);

        ExpenseClaimVo result = service.unpay(id, allScope);

        assertSame(detail, result);
        InOrder order = inOrder(claimRepository, claimService);
        order.verify(claimRepository).lockByIdForUpdate(id);
        order.verify(claimRepository).clearPaid(id);
        order.verify(claimService).detail(2L, id);
        verify(claimRepository, never()).getById(any());
    }

    @Test
    void unpayCasZeroRereadWithAlreadyUnpaidStateIsNoOp() {
        long id = 10L;
        when(claimRepository.lockByIdForUpdate(id))
                .thenReturn(Optional.of(claim(id, 2L, 100L, 2, 1)),
                        Optional.of(claim(id, 2L, 100L, 2, 0)));
        when(claimRepository.clearPaid(id)).thenReturn(0);
        ExpenseClaimVo detail = vo(0);
        when(claimService.detail(2L, id)).thenReturn(detail);

        ExpenseClaimVo result = service.unpay(id, allScope);

        assertSame(detail, result);
        assertEquals(0, result.getPayStatus());
        verify(claimRepository, times(2)).lockByIdForUpdate(id);
        verify(claimRepository, never()).getById(any());
    }

    @Test
    void unpayCasZeroRereadWithDifferentStateIsConflict() {
        long id = 10L;
        ExpenseClaim stillPaid = claim(id, 2L, 100L, 2, 1);
        when(claimRepository.lockByIdForUpdate(id))
                .thenReturn(Optional.of(stillPaid), Optional.of(stillPaid));
        when(claimRepository.clearPaid(id)).thenReturn(0);

        BusinessException conflict = assertThrows(BusinessException.class,
                () -> service.unpay(id, allScope));

        assertEquals(201, conflict.getCode());
        assertEquals("单据状态已变化，请刷新后重试", conflict.getMessage());
        verify(claimRepository, times(2)).lockByIdForUpdate(id);
        verify(claimRepository, never()).getById(any());
        verify(claimService, never()).detail(any(), any());
    }

    @Test
    void unpayRejectsNonApprovedAndUnpaidWithCompatibleMessages() {
        long submitted = 11L;
        when(claimRepository.lockByIdForUpdate(submitted))
                .thenReturn(Optional.of(claim(submitted, 2L, 100L, 1, 1)));
        BusinessException nonApproved = assertThrows(BusinessException.class,
                () -> service.unpay(submitted, allScope));
        assertEquals(201, nonApproved.getCode());
        assertEquals("只有已通过的报销单可以撤销付款", nonApproved.getMessage());

        long unpaid = 12L;
        when(claimRepository.lockByIdForUpdate(unpaid))
                .thenReturn(Optional.of(claim(unpaid, 2L, 100L, 2, 0)));
        BusinessException alreadyUnpaid = assertThrows(BusinessException.class,
                () -> service.unpay(unpaid, allScope));
        assertEquals(201, alreadyUnpaid.getCode());
        assertEquals("只有已付款的报销单可以撤销付款", alreadyUnpaid.getMessage());

        verify(claimRepository, never()).clearPaid(any());
        verify(claimService, never()).detail(any(), any());
    }

    @Test
    void payAndUnpayRejectOutOfScopeBeforeCheckingStatus() {
        DataScope grantedDept100 = DataScope.of(Set.of(100L), null);
        long outOfScope = 13L;
        when(claimRepository.lockByIdForUpdate(outOfScope))
                .thenReturn(Optional.of(claim(outOfScope, 5L, 101L, 1, 0)));

        BusinessException payRejected = assertThrows(BusinessException.class,
                () -> service.pay(outOfScope, 99L, grantedDept100));
        assertEquals(201, payRejected.getCode());
        assertEquals("报销单不存在", payRejected.getMessage());

        BusinessException unpayRejected = assertThrows(BusinessException.class,
                () -> service.unpay(outOfScope, grantedDept100));
        assertEquals(201, unpayRejected.getCode());
        assertEquals("报销单不存在", unpayRejected.getMessage());

        verify(claimRepository, times(2)).lockByIdForUpdate(outOfScope);
        verify(claimRepository, never()).getById(any());
        verify(claimRepository, never()).markPaid(any(), any(), any());
        verify(claimRepository, never()).clearPaid(any());
        verify(claimService, never()).detail(any(), any());
    }

    @Test
    void payAndUnpayRejectMissingClaimOrScopeAsNotFound() {
        when(claimRepository.lockByIdForUpdate(404L)).thenReturn(Optional.empty());

        BusinessException missingPay = assertThrows(BusinessException.class,
                () -> service.pay(404L, 99L, allScope));
        assertEquals(201, missingPay.getCode());
        assertEquals("报销单不存在", missingPay.getMessage());

        BusinessException nullScope = assertThrows(BusinessException.class,
                () -> service.unpay(404L, null));
        assertEquals(201, nullScope.getCode());
        assertEquals("报销单不存在", nullScope.getMessage());

        verify(claimRepository, times(1)).lockByIdForUpdate(404L);
        verify(claimRepository, never()).getById(any());
    }

    private static ExpenseClaim claim(long id, long applicantId, long deptId, int status,
                                      int payStatus) {
        ExpenseClaim claim = new ExpenseClaim();
        claim.setId(id);
        claim.setApplicantId(applicantId);
        claim.setDeptId(deptId);
        claim.setStatus(status);
        claim.setPayStatus(payStatus);
        return claim;
    }

    private static ExpenseClaimVo vo(int payStatus) {
        ExpenseClaimVo vo = new ExpenseClaimVo();
        vo.setPayStatus(payStatus);
        return vo;
    }
}
