package com.lautung.lingshu.oa.expense.condition;

import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimItemRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimItem;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 报销条件字段提供方（#577）：声明字段齐全，取值只信服务端单据与明细重算。 */
class ExpenseConditionFieldProviderTest {

    private final ExpenseClaimRepository claimRepository = mock(ExpenseClaimRepository.class);
    private final ExpenseClaimItemRepository itemRepository = mock(ExpenseClaimItemRepository.class);
    private final ExpenseUserRepository userRepository = mock(ExpenseUserRepository.class);
    private final SysDictService dictService = mock(SysDictService.class);
    private final ExpenseConditionFieldProvider provider = new ExpenseConditionFieldProvider(
            claimRepository, itemRepository, userRepository, dictService);

    @BeforeEach
    void setUp() {
        when(dictService.findEnabledData("expense_type")).thenReturn(List.of(
                dict("1", "交通"), dict("2", "餐饮")));
    }

    @Test
    void declaresAmountDeptAndApplicantFieldsWithOperators() {
        assertEquals(ExpenseBusinessTypes.CLAIM, provider.businessType());

        List<ConditionFieldDefinition> fields = provider.fields();
        assertEquals(List.of("totalAmount", "applicantDeptId", "applicantId"),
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
        assertEquals("100", values.get("applicantDeptId"));
        assertEquals("2", values.get("applicantId"));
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

    private static ExpenseClaimItem item(String type, String amount) {
        ExpenseClaimItem item = new ExpenseClaimItem();
        item.setExpenseDate(LocalDate.now());
        item.setExpenseType(type);
        item.setAmount(new BigDecimal(amount));
        return item;
    }
}
