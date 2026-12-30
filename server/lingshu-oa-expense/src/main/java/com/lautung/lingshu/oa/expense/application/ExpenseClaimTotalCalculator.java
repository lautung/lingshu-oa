package com.lautung.lingshu.oa.expense.application;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimItem;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * 报销明细合计口径（#577，ADR 0072/0094）：提交前复核与条件字段快照共用同一份
 * 「明细合法 + 合计重算」规则，保证条件判断用的报销合计只信服务端按费用明细算出的值，
 * 不读取客户端提交的单头金额。
 */
public final class ExpenseClaimTotalCalculator {

    public static final int MAX_ITEMS = 50;

    private ExpenseClaimTotalCalculator() {
    }

    /** 明细统计结果（#596）：合计、条数与单笔最高金额共用同一份明细校验口径。 */
    public record Summary(BigDecimal totalAmount, int itemCount, BigDecimal maxItemAmount) {
    }

    /** 校验明细并返回精确到两位小数的合计；任何一条不合法都按 201 明确拒绝。 */
    public static BigDecimal recompute(
            List<ExpenseClaimItem> items, Set<String> enabledTypes, LocalDate today) {
        return summarize(items, enabledTypes, today).totalAmount();
    }

    /** 校验明细并统计合计、条数与单笔最高金额；任何一条不合法都按 201 明确拒绝。 */
    public static Summary summarize(
            List<ExpenseClaimItem> items, Set<String> enabledTypes, LocalDate today) {
        if (items == null || items.isEmpty()) {
            throw new BusinessException(201, "至少需要一条费用明细");
        }
        if (items.size() > MAX_ITEMS) {
            throw new BusinessException(201, "费用明细不能超过 " + MAX_ITEMS + " 条");
        }
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal max = BigDecimal.ZERO;
        for (ExpenseClaimItem item : items) {
            if (item.getExpenseDate() == null || item.getExpenseDate().isAfter(today)) {
                throw new BusinessException(201, "费用发生日期不合法");
            }
            if (item.getExpenseType() == null || enabledTypes == null
                    || !enabledTypes.contains(item.getExpenseType())) {
                throw new BusinessException(201, "费用类型不合法");
            }
            if (item.getAmount() == null || item.getAmount().signum() <= 0) {
                throw new BusinessException(201, "费用金额必须大于 0");
            }
            total = total.add(item.getAmount());
            if (item.getAmount().compareTo(max) > 0) {
                max = item.getAmount();
            }
        }
        return new Summary(
                total.setScale(2, RoundingMode.HALF_UP),
                items.size(),
                max.setScale(2, RoundingMode.HALF_UP));
    }
}
