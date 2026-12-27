package com.lautung.lingshu.oa.vo.expense;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** #503：报销子 DTO 的 JSR-303 约束镜像服务层 validate 的文案。 */
class ExpenseChildDtoValidationTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void itemConstraintsMirrorServiceRules() {
        assertEquals(Set.of(), messages(validItem()));

        ExpenseClaimItemRequest missingDate = validItem();
        missingDate.setExpenseDate(null);
        assertEquals(Set.of("费用发生日期不能为空"), messages(missingDate));

        ExpenseClaimItemRequest missingAmount = validItem();
        missingAmount.setAmount(null);
        assertEquals(Set.of("费用金额必须大于 0"), messages(missingAmount));

        ExpenseClaimItemRequest zeroAmount = validItem();
        zeroAmount.setAmount(BigDecimal.ZERO);
        assertEquals(Set.of("费用金额必须大于 0"), messages(zeroAmount));

        ExpenseClaimItemRequest negativeAmount = validItem();
        negativeAmount.setAmount(new BigDecimal("-5"));
        assertEquals(Set.of("费用金额必须大于 0"), messages(negativeAmount));

        ExpenseClaimItemRequest tooManyDecimals = validItem();
        tooManyDecimals.setAmount(new BigDecimal("1.234"));
        assertEquals(Set.of("费用金额最多两位小数"), messages(tooManyDecimals));

        ExpenseClaimItemRequest overLimit = validItem();
        overLimit.setAmount(new BigDecimal("1000000000000"));
        assertEquals(Set.of("费用金额超出上限"), messages(overLimit));

        ExpenseClaimItemRequest twentyDigitOverLimit = validItem();
        twentyDigitOverLimit.setAmount(new BigDecimal("10000000000000000000"));
        assertEquals(Set.of("费用金额超出上限"), messages(twentyDigitOverLimit));

        ExpenseClaimItemRequest scientificOverLimit = validItem();
        scientificOverLimit.setAmount(new BigDecimal("1e20"));
        assertEquals(Set.of("费用金额超出上限"), messages(scientificOverLimit));

        ExpenseClaimItemRequest overLimitWithThreeDecimals = validItem();
        overLimitWithThreeDecimals.setAmount(new BigDecimal("1000000000000.123"));
        assertEquals(Set.of("费用金额超出上限"), messages(overLimitWithThreeDecimals));

        ExpenseClaimItemRequest atLimit = validItem();
        atLimit.setAmount(new BigDecimal("999999999999.99"));
        assertEquals(Set.of(), messages(atLimit));
        atLimit.setAmount(new BigDecimal("999999999999.990"));
        assertEquals(Set.of("费用金额最多两位小数"), messages(atLimit));

        ExpenseClaimItemRequest longDescription = validItem();
        longDescription.setDescription("a".repeat(256));
        assertEquals(Set.of("费用说明不能超过 255 个字符"), messages(longDescription));

        ExpenseClaimItemRequest negativeInvoiceRef = validItem();
        negativeInvoiceRef.setInvoiceRef(-1);
        assertEquals(Set.of("费用明细引用的发票不合法"), messages(negativeInvoiceRef));
    }

    @Test
    void invoiceConstraintsMirrorServiceRules() {
        assertEquals(Set.of(), messages(validInvoice()));

        ExpenseInvoiceRequest longNo = validInvoice();
        longNo.setInvoiceNo("N".repeat(65));
        assertEquals(Set.of("发票号不能超过 64 个字符"), messages(longNo));
        ExpenseInvoiceRequest paddedNo = validInvoice();
        paddedNo.setInvoiceNo("N".repeat(64) + " ");
        assertEquals(Set.of("发票号不能超过 64 个字符"), messages(paddedNo));
        ExpenseInvoiceRequest maxNo = validInvoice();
        maxNo.setInvoiceNo("N".repeat(64));
        assertEquals(Set.of(), messages(maxNo));

        ExpenseInvoiceRequest longCode = validInvoice();
        longCode.setInvoiceCode("C".repeat(65));
        assertEquals(Set.of("发票代码不能超过 64 个字符"), messages(longCode));
        ExpenseInvoiceRequest paddedCode = validInvoice();
        paddedCode.setInvoiceCode("C".repeat(64) + " ");
        assertEquals(Set.of("发票代码不能超过 64 个字符"), messages(paddedCode));
        ExpenseInvoiceRequest maxCode = validInvoice();
        maxCode.setInvoiceCode("C".repeat(64));
        assertEquals(Set.of(), messages(maxCode));

        ExpenseInvoiceRequest negativeAmount = validInvoice();
        negativeAmount.setAmount(new BigDecimal("-0.01"));
        assertEquals(Set.of("发票金额不能为负数"), messages(negativeAmount));

        ExpenseInvoiceRequest tooManyDecimals = validInvoice();
        tooManyDecimals.setAmount(new BigDecimal("1.234"));
        assertEquals(Set.of("发票金额最多两位小数"), messages(tooManyDecimals));

        ExpenseInvoiceRequest overLimit = validInvoice();
        overLimit.setAmount(new BigDecimal("1000000000000"));
        assertEquals(Set.of("发票金额超出上限"), messages(overLimit));

        ExpenseInvoiceRequest twentyDigitOverLimit = validInvoice();
        twentyDigitOverLimit.setAmount(new BigDecimal("10000000000000000000"));
        assertEquals(Set.of("发票金额超出上限"), messages(twentyDigitOverLimit));

        ExpenseInvoiceRequest scientificOverLimit = validInvoice();
        scientificOverLimit.setAmount(new BigDecimal("1e20"));
        assertEquals(Set.of("发票金额超出上限"), messages(scientificOverLimit));

        ExpenseInvoiceRequest overLimitWithThreeDecimals = validInvoice();
        overLimitWithThreeDecimals.setAmount(new BigDecimal("1000000000000.123"));
        assertEquals(Set.of("发票金额超出上限"), messages(overLimitWithThreeDecimals));

        ExpenseInvoiceRequest atLimit = validInvoice();
        atLimit.setAmount(new BigDecimal("999999999999.99"));
        assertEquals(Set.of(), messages(atLimit));
        atLimit.setAmount(new BigDecimal("0.001"));
        assertEquals(Set.of("发票金额最多两位小数"), messages(atLimit));

        ExpenseInvoiceRequest longRemark = validInvoice();
        longRemark.setRemark("R".repeat(256));
        assertEquals(Set.of("发票备注不能超过 255 个字符"), messages(longRemark));
    }

    private static ExpenseClaimItemRequest validItem() {
        ExpenseClaimItemRequest item = new ExpenseClaimItemRequest();
        item.setExpenseDate(LocalDate.of(2026, 1, 15));
        item.setExpenseType("1");
        item.setAmount(new BigDecimal("12.50"));
        return item;
    }

    private static ExpenseInvoiceRequest validInvoice() {
        ExpenseInvoiceRequest invoice = new ExpenseInvoiceRequest();
        invoice.setInvoiceNo("INV-1");
        invoice.setInvoiceCode("CODE-1");
        invoice.setAmount(new BigDecimal("12.50"));
        invoice.setInvoiceDate(LocalDate.of(2026, 1, 15));
        invoice.setRemark("备注");
        return invoice;
    }

    private static Set<String> messages(Object request) {
        return VALIDATOR.validate(request).stream()
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.toSet());
    }
}
