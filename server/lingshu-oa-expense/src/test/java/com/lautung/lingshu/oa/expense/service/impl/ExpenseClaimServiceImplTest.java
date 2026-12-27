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
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 报销草稿服务校验单测（#501）：发票号/代码按原始长度（与 DTO @Size 一致），trim 后不放松上限；
 * 同时逐条比对 DTO 注解与服务层 validate 对同一非法载荷的文案，防止两层重复的约束漂移。
 */
class ExpenseClaimServiceImplTest {

    private static final Validator VALIDATOR =
            Validation.buildDefaultValidatorFactory().getValidator();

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
        when(userRepository.findDeptId(1L)).thenReturn(null);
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

    @Test
    void dtoAndServiceValidationMessagesStayInSyncForSharedRules() {
        ExpenseClaimSaveRequest noItems = validRequest();
        noItems.setItems(List.of());
        assertValidationAgreement(noItems, "至少需要一条费用明细");

        ExpenseClaimSaveRequest tooManyItems = validRequest();
        List<ExpenseClaimItemRequest> fiftyOneItems = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            fiftyOneItems.add(validItem());
        }
        tooManyItems.setItems(fiftyOneItems);
        assertValidationAgreement(tooManyItems, "费用明细不能超过 50 条");

        ExpenseClaimSaveRequest tooManyInvoices = validRequest();
        List<ExpenseInvoiceRequest> fiftyOneInvoices = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            fiftyOneInvoices.add(validInvoice());
        }
        tooManyInvoices.setInvoices(fiftyOneInvoices);
        assertValidationAgreement(tooManyInvoices, "发票不能超过 50 条");

        ExpenseClaimSaveRequest missingDate = validRequest();
        missingDate.getItems().get(0).setExpenseDate(null);
        assertValidationAgreement(missingDate, "费用发生日期不能为空");

        assertItemAmountAgreement(null, "费用金额必须大于 0");
        assertItemAmountAgreement(BigDecimal.ZERO, "费用金额必须大于 0");
        assertItemAmountAgreement(new BigDecimal("-5"), "费用金额必须大于 0");
        assertItemAmountAgreement(new BigDecimal("1.234"), "费用金额最多两位小数");
        assertItemAmountAgreement(new BigDecimal("1000000000000"), "费用金额超出上限");
        assertItemAmountAgreement(new BigDecimal("10000000000000000000"), "费用金额超出上限");
        assertItemAmountAgreement(new BigDecimal("1e20"), "费用金额超出上限");
        assertItemAmountAgreement(new BigDecimal("1000000000000.123"), "费用金额超出上限");

        ExpenseClaimSaveRequest longDescription = validRequest();
        longDescription.getItems().get(0).setDescription("a".repeat(256));
        assertValidationAgreement(longDescription, "费用说明不能超过 255 个字符");

        ExpenseClaimSaveRequest badInvoiceRef = validRequest();
        badInvoiceRef.getItems().get(0).setInvoiceRef(-1);
        assertValidationAgreement(badInvoiceRef, "费用明细引用的发票不合法");

        assertInvoiceFieldAgreement("invoiceNo", "N".repeat(65), "发票号不能超过 64 个字符");
        assertInvoiceFieldAgreement("invoiceNo", "N".repeat(64) + " ", "发票号不能超过 64 个字符");
        assertInvoiceFieldAgreement("invoiceCode", "C".repeat(65), "发票代码不能超过 64 个字符");
        assertInvoiceFieldAgreement("invoiceCode", "C".repeat(64) + " ", "发票代码不能超过 64 个字符");
        assertInvoiceAmountAgreement(new BigDecimal("-0.01"), "发票金额不能为负数");
        assertInvoiceAmountAgreement(new BigDecimal("1.234"), "发票金额最多两位小数");
        assertInvoiceAmountAgreement(new BigDecimal("1000000000000"), "发票金额超出上限");
        assertInvoiceAmountAgreement(new BigDecimal("10000000000000000000"), "发票金额超出上限");
        assertInvoiceAmountAgreement(new BigDecimal("1e20"), "发票金额超出上限");
        assertInvoiceAmountAgreement(new BigDecimal("1000000000000.123"), "发票金额超出上限");
        assertInvoiceFieldAgreement("remark", "R".repeat(256), "发票备注不能超过 255 个字符");

        ExpenseClaimSaveRequest longReason = validRequest();
        longReason.setReason("x".repeat(256));
        assertValidationAgreement(longReason, "事由不能超过 255 个字符");
    }

    private void assertItemAmountAgreement(BigDecimal amount, String expectedMessage) {
        ExpenseClaimSaveRequest request = validRequest();
        request.getItems().get(0).setAmount(amount);
        assertValidationAgreement(request, expectedMessage);
    }

    private void assertInvoiceAmountAgreement(BigDecimal amount, String expectedMessage) {
        ExpenseClaimSaveRequest request = validRequest();
        request.getInvoices().get(0).setAmount(amount);
        assertValidationAgreement(request, expectedMessage);
    }

    private void assertInvoiceFieldAgreement(String field, String value, String expectedMessage) {
        ExpenseClaimSaveRequest request = validRequest();
        ExpenseInvoiceRequest invoice = request.getInvoices().get(0);
        switch (field) {
            case "invoiceNo" -> invoice.setInvoiceNo(value);
            case "invoiceCode" -> invoice.setInvoiceCode(value);
            case "remark" -> invoice.setRemark(value);
            default -> throw new IllegalArgumentException(field);
        }
        assertValidationAgreement(request, expectedMessage);
    }

    private void assertValidationAgreement(ExpenseClaimSaveRequest request, String expectedMessage) {
        Set<String> dtoMessages = VALIDATOR.validate(request).stream()
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.toSet());
        assertEquals(Set.of(expectedMessage), dtoMessages,
                "DTO 校验文案应与期望一致: " + request);

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.saveDraft(1L, request));
        assertEquals(201, rejection.getCode());
        assertEquals(expectedMessage, rejection.getMessage(),
                "服务层 validate 文案应与 DTO 一致");
    }

    private static ExpenseClaimSaveRequest validRequest() {
        ExpenseClaimSaveRequest request = new ExpenseClaimSaveRequest();
        request.setReason("测试");
        request.setItems(List.of(validItem()));
        request.setInvoices(List.of(validInvoice()));
        return request;
    }

    private static ExpenseClaimItemRequest validItem() {
        ExpenseClaimItemRequest item = new ExpenseClaimItemRequest();
        item.setExpenseDate(LocalDate.now());
        item.setExpenseType("1");
        item.setAmount(new BigDecimal("12.50"));
        return item;
    }

    private static ExpenseInvoiceRequest validInvoice() {
        ExpenseInvoiceRequest invoice = new ExpenseInvoiceRequest();
        invoice.setInvoiceNo("INV-1");
        invoice.setInvoiceCode("CODE-1");
        invoice.setAmount(new BigDecimal("12.50"));
        return invoice;
    }
}
