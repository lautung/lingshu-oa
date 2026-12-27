package com.lautung.lingshu.oa.expense.service.impl;

import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.expense.application.ExpenseClaimSubmitter;
import com.lautung.lingshu.oa.expense.application.ExpenseDocumentLifecycle;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimItemRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseInvoiceRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimItemRequest;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimSaveRequest;
import com.lautung.lingshu.oa.vo.expense.ExpenseInvoiceRequest;
import com.lautung.lingshu.oa.vo.system.DictDataVo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 报销草稿服务校验口径单测（#501）：发票号/代码按原始长度（与 DTO @Size 一致），trim 后不放松上限。 */
class ExpenseClaimServiceImplTest {

    private final ExpenseClaimRepository claimRepository = mock(ExpenseClaimRepository.class);

    private final ExpenseUserRepository userRepository = mock(ExpenseUserRepository.class);

    private final SysDictService dictService = mock(SysDictService.class);

    private final ExpenseClaimServiceImpl service = new ExpenseClaimServiceImpl(
            claimRepository,
            mock(ExpenseClaimItemRepository.class),
            mock(ExpenseInvoiceRepository.class),
            userRepository,
            dictService,
            mock(BusinessApprovalReader.class),
            mock(AttachmentService.class),
            mock(ExpenseDocumentLifecycle.class),
            mock(ExpenseClaimSubmitter.class),
            mock(PlatformTransactionManager.class));

    @BeforeEach
    void setUp() {
        when(dictService.findEnabledData("expense_type"))
                .thenReturn(List.of(new DictDataVo("交通", "1", 1)));
    }

    @Test
    void rejectsInvoiceNoOver64OriginalCharactersEvenWhenTrimmedFits() {
        ExpenseClaimSaveRequest request = validRequest();
        request.getInvoices().get(0).setInvoiceNo("N".repeat(64) + " ");

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.saveDraft(1L, request));

        assertEquals(201, rejection.getCode());
        assertEquals("发票号不能超过 64 个字符", rejection.getMessage());
    }

    @Test
    void rejectsInvoiceCodeOver64OriginalCharactersEvenWhenTrimmedFits() {
        ExpenseClaimSaveRequest request = validRequest();
        request.getInvoices().get(0).setInvoiceCode("C".repeat(64) + " ");

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.saveDraft(1L, request));

        assertEquals(201, rejection.getCode());
        assertEquals("发票代码不能超过 64 个字符", rejection.getMessage());
    }

    @Test
    void acceptsInvoiceNoAndCodeAtRawLength64() {
        ExpenseClaimSaveRequest request = validRequest();
        request.getInvoices().get(0).setInvoiceNo("N".repeat(64));
        request.getInvoices().get(0).setInvoiceCode("C".repeat(64));
        when(userRepository.findDeptId(1L)).thenReturn(null);

        BusinessException reachedDeptCheck = assertThrows(BusinessException.class,
                () -> service.saveDraft(1L, request));

        // 校验通过后才会走到部门校验；没有报发票号/代码超长。
        assertEquals("申请人没有所属部门，不能保存报销单", reachedDeptCheck.getMessage());
    }

    private static ExpenseClaimSaveRequest validRequest() {
        ExpenseClaimItemRequest item = new ExpenseClaimItemRequest();
        item.setExpenseDate(LocalDate.now());
        item.setExpenseType("1");
        item.setAmount(new BigDecimal("12.50"));

        ExpenseInvoiceRequest invoice = new ExpenseInvoiceRequest();
        invoice.setInvoiceNo("INV-1");
        invoice.setInvoiceCode("CODE-1");
        invoice.setAmount(new BigDecimal("12.50"));

        ExpenseClaimSaveRequest request = new ExpenseClaimSaveRequest();
        request.setReason("测试");
        request.setItems(List.of(item));
        request.setInvoices(List.of(invoice));
        return request;
    }
}
