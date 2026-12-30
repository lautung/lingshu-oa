package com.lautung.lingshu.oa.expense.condition;

import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimItemRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseInvoiceRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimItem;
import com.lautung.lingshu.oa.model.expense.ExpenseInvoice;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.process.attachment.AttachmentView;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionOperator;
import com.lautung.lingshu.oa.vo.system.DictDataVo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 报销条件字段提供方（#577）：声明字段齐全，取值只信服务端单据与明细重算。 */
class ExpenseConditionFieldProviderTest {

    private final ExpenseClaimRepository claimRepository = mock(ExpenseClaimRepository.class);
    private final ExpenseClaimItemRepository itemRepository = mock(ExpenseClaimItemRepository.class);
    private final ExpenseInvoiceRepository invoiceRepository = mock(ExpenseInvoiceRepository.class);
    private final ExpenseUserRepository userRepository = mock(ExpenseUserRepository.class);
    private final SysDictService dictService = mock(SysDictService.class);
    private final AttachmentService attachmentService = mock(AttachmentService.class);
    private final ExpenseConditionFieldProvider provider = new ExpenseConditionFieldProvider(
            claimRepository, itemRepository, invoiceRepository, userRepository, dictService,
            attachmentService);

    @BeforeEach
    void setUp() {
        when(dictService.findEnabledData("expense_type")).thenReturn(List.of(
                dict("1", "交通"), dict("2", "餐饮")));
    }

    @Test
    void declaresExpenseDetailAndOrganizationFieldsWithOperators() {
        assertEquals(ExpenseBusinessTypes.CLAIM, provider.businessType());

        List<ConditionFieldDefinition> fields = provider.fields();
        assertEquals(List.of("totalAmount", "applicantDeptId", "applicantId",
                        "itemCount", "maxItemAmount", "expenseTypes",
                        "hasAttachment", "attachmentCount"),
                fields.stream().map(ConditionFieldDefinition::field).toList());
        assertEquals("报销合计", fields.get(0).label());
        assertEquals(ConditionFieldType.AMOUNT, fields.get(0).type());
        assertEquals(List.of(ConditionOperator.GT, ConditionOperator.GTE, ConditionOperator.EQ,
                ConditionOperator.NE, ConditionOperator.LT, ConditionOperator.LTE,
                ConditionOperator.BETWEEN), fields.get(0).operators());
        assertEquals(ConditionFieldType.DEPT, fields.get(1).type());
        assertEquals(List.of(ConditionOperator.IN, ConditionOperator.NOT_IN), fields.get(1).operators());
        assertEquals(ConditionFieldType.USER, fields.get(2).type());
        assertEquals(List.of(ConditionOperator.IN, ConditionOperator.NOT_IN), fields.get(2).operators());
        assertEquals("明细数量", fields.get(3).label());
        assertEquals(ConditionFieldType.NUMBER, fields.get(3).type());
        assertEquals(List.of(ConditionOperator.GT, ConditionOperator.GTE, ConditionOperator.EQ,
                ConditionOperator.NE, ConditionOperator.LT, ConditionOperator.LTE,
                ConditionOperator.BETWEEN), fields.get(3).operators());
        assertEquals("单笔最高金额", fields.get(4).label());
        assertEquals(ConditionFieldType.AMOUNT, fields.get(4).type());
        assertEquals(List.of(ConditionOperator.GT, ConditionOperator.GTE, ConditionOperator.EQ,
                ConditionOperator.NE, ConditionOperator.LT, ConditionOperator.LTE,
                ConditionOperator.BETWEEN), fields.get(4).operators());
        assertEquals("任一费用类型", fields.get(5).label());
        assertEquals(ConditionFieldType.MULTI_OPTION, fields.get(5).type());
        assertEquals(List.of(ConditionOperator.CONTAINS_ANY), fields.get(5).operators());
        assertEquals(List.of(
                new ConditionFieldDefinition.Option("交通", "1"),
                new ConditionFieldDefinition.Option("餐饮", "2")), fields.get(5).options());
        assertEquals("是否有附件", fields.get(6).label());
        assertEquals(ConditionFieldType.BOOLEAN, fields.get(6).type());
        assertEquals(List.of(ConditionOperator.IS_TRUE, ConditionOperator.IS_FALSE),
                fields.get(6).operators());
        assertEquals("附件数量", fields.get(7).label());
        assertEquals(ConditionFieldType.NUMBER, fields.get(7).type());
        assertEquals(List.of(ConditionOperator.GT, ConditionOperator.GTE, ConditionOperator.EQ,
                ConditionOperator.NE, ConditionOperator.LT, ConditionOperator.LTE,
                ConditionOperator.BETWEEN), fields.get(7).operators());
    }

    @Test
    void recomputesTotalFromItemsInsteadOfTrustingClaimTotal() {
        ExpenseClaim claim = claim(7L, 2L, 100L, new BigDecimal("1.00"));
        when(claimRepository.getById(7L)).thenReturn(claim);
        when(itemRepository.listByClaimId(7L)).thenReturn(List.of(
                item("1", "4999.99"), item("2", "0.02")));

        Map<String, Object> values = provider.values(
                new BusinessConditionContext(2L, ExpenseBusinessTypes.CLAIM, 7L, null));

        assertEquals(new BigDecimal("5000.01"), values.get("totalAmount"));
        assertEquals(2, values.get("itemCount"));
        assertEquals(new BigDecimal("4999.99"), values.get("maxItemAmount"));
        assertEquals(List.of("1", "2"), values.get("expenseTypes"));
        assertEquals("100", values.get("applicantDeptId"));
        assertEquals("2", values.get("applicantId"));
        assertEquals(false, values.get("hasAttachment"));
        assertEquals(0, values.get("attachmentCount"));
    }

    @Test
    void computesItemCountMaxAmountAndDistinctExpenseTypesFromItems() {
        when(claimRepository.getById(7L)).thenReturn(claim(7L, 2L, 100L, new BigDecimal("1.00")));
        when(itemRepository.listByClaimId(7L)).thenReturn(List.of(
                item("1", "100.00"), item("2", "300.50"), item("1", "200.00")));

        Map<String, Object> values = provider.values(
                new BusinessConditionContext(2L, ExpenseBusinessTypes.CLAIM, 7L, null));

        assertEquals(new BigDecimal("600.50"), values.get("totalAmount"));
        assertEquals(3, values.get("itemCount"));
        assertEquals(new BigDecimal("300.50"), values.get("maxItemAmount"));
        assertEquals(List.of("1", "2"), values.get("expenseTypes"));
    }

    @Test
    void countsInitiationAttachmentsWithoutReadingFileNames() {
        when(claimRepository.getById(7L)).thenReturn(claim(7L, 2L, 100L, new BigDecimal("1.00")));
        when(itemRepository.listByClaimId(7L)).thenReturn(List.of(item("1", "100.00")));
        when(invoiceRepository.listByClaimId(7L)).thenReturn(List.of(
                invoice(11L), invoice(12L)));
        when(attachmentService.listAttachedBusinessViews("expense.invoice", List.of(11L, 12L)))
                .thenReturn(Map.of(
                        11L, List.of(view(1L, "secret-invoice.pdf"), view(2L, "second.pdf")),
                        12L, List.of(view(3L, "third.pdf"))));

        Map<String, Object> values = provider.values(
                new BusinessConditionContext(2L, ExpenseBusinessTypes.CLAIM, 7L, null));

        assertEquals(true, values.get("hasAttachment"));
        assertEquals(3, values.get("attachmentCount"));
        assertFalse(String.valueOf(values).contains("secret-invoice.pdf"));
    }

    @Test
    void missingClaimOrDepartmentExplicitlyBlocksMapping() {
        when(claimRepository.getById(99L)).thenReturn(null);
        BusinessException missingClaim = assertThrows(BusinessException.class,
                () -> provider.values(new BusinessConditionContext(
                        2L, ExpenseBusinessTypes.CLAIM, 99L, null)));
        assertEquals(201, missingClaim.getCode());
        assertEquals("条件字段映射失败：报销单不存在", missingClaim.getMessage());

        when(claimRepository.getById(8L)).thenReturn(claim(8L, 2L, null, BigDecimal.ZERO));
        when(userRepository.findDeptId(2L)).thenReturn(null);
        BusinessException missingDept = assertThrows(BusinessException.class,
                () -> provider.values(new BusinessConditionContext(
                        2L, ExpenseBusinessTypes.CLAIM, 8L, null)));
        assertEquals(201, missingDept.getCode());
        assertEquals("条件字段映射失败：申请部门缺失", missingDept.getMessage());

        ExpenseClaim otherApplicant = claim(9L, 3L, 100L, BigDecimal.ZERO);
        when(claimRepository.getById(9L)).thenReturn(otherApplicant);
        BusinessException mismatch = assertThrows(BusinessException.class,
                () -> provider.values(new BusinessConditionContext(
                        2L, ExpenseBusinessTypes.CLAIM, 9L, null)));
        assertEquals(201, mismatch.getCode());
        assertEquals("条件字段映射失败：申请人与报销单不一致", mismatch.getMessage());
    }

    @Test
    void invalidItemsBlockMappingExplicitly() {
        when(claimRepository.getById(7L)).thenReturn(claim(7L, 2L, 100L, BigDecimal.ZERO));
        when(itemRepository.listByClaimId(7L)).thenReturn(List.of());

        BusinessException failure = assertThrows(BusinessException.class,
                () -> provider.values(new BusinessConditionContext(
                        2L, ExpenseBusinessTypes.CLAIM, 7L, null)));
        assertEquals(201, failure.getCode());
        assertEquals("条件字段映射失败：至少需要一条费用明细", failure.getMessage());
    }

    private static DictDataVo dict(String value, String label) {
        return new DictDataVo(label, value, 1);
    }

    private static ExpenseClaim claim(Long id, Long applicantId, Long deptId, BigDecimal total) {
        ExpenseClaim claim = new ExpenseClaim();
        claim.setId(id);
        claim.setApplicantId(applicantId);
        claim.setDeptId(deptId);
        claim.setTotalAmount(total);
        return claim;
    }

    private static ExpenseInvoice invoice(Long id) {
        ExpenseInvoice invoice = new ExpenseInvoice();
        invoice.setId(id);
        return invoice;
    }

    private static AttachmentView view(Long id, String fileName) {
        return new AttachmentView(id, fileName, "application/pdf", 42L, new java.util.Date());
    }

    private static ExpenseClaimItem item(String type, String amount) {
        ExpenseClaimItem item = new ExpenseClaimItem();
        item.setExpenseDate(LocalDate.now());
        item.setExpenseType(type);
        item.setAmount(new BigDecimal(amount));
        return item;
    }
}
