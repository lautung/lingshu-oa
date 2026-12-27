package com.lautung.lingshu.oa.expense.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.expense.mapper.ExpenseInvoiceMapper;
import com.lautung.lingshu.oa.model.expense.ExpenseInvoice;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 报销发票元数据持久化入口（#452，ADR 0086）：按单读与归属判存收在这里，
 * service/attachment 不再构造 Wrapper。
 */
@Repository
public class ExpenseInvoiceRepository extends CrudRepository<ExpenseInvoiceMapper, ExpenseInvoice> {

    /** 某单全部发票，按 {@code sort_no}、{@code id} 升序。 */
    public List<ExpenseInvoice> listByClaimId(Long claimId) {
        return baseMapper.selectList(new LambdaQueryWrapper<ExpenseInvoice>()
                .eq(ExpenseInvoice::getClaimId, claimId)
                .orderByAsc(ExpenseInvoice::getSortNo)
                .orderByAsc(ExpenseInvoice::getId));
    }

    /**
     * 多张单据的发票按 claim_id 分组（#504，低 228-1）：一次查询取回列表页全部发票合计，
     * 组内仍按 {@code sort_no}、{@code id} 升序；空集合不查库。
     */
    public Map<Long, List<ExpenseInvoice>> listByClaimIds(Collection<Long> claimIds) {
        if (claimIds == null || claimIds.isEmpty()) {
            return Map.of();
        }
        List<Long> distinct = claimIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        List<ExpenseInvoice> rows = baseMapper.selectList(new LambdaQueryWrapper<ExpenseInvoice>()
                .in(ExpenseInvoice::getClaimId, distinct)
                .orderByAsc(ExpenseInvoice::getSortNo)
                .orderByAsc(ExpenseInvoice::getId));
        Map<Long, List<ExpenseInvoice>> grouped = new LinkedHashMap<>();
        for (ExpenseInvoice row : rows) {
            grouped.computeIfAbsent(row.getClaimId(), key -> new ArrayList<>()).add(row);
        }
        return grouped;
    }

    /** 发票行是否属于给定单据（未删由 {@code @TableLogic} 拦截）。 */
    public boolean existsForClaim(Long invoiceId, Long claimId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<ExpenseInvoice>()
                .eq(ExpenseInvoice::getId, invoiceId)
                .eq(ExpenseInvoice::getClaimId, claimId));
        return count != null && count > 0;
    }

    /**
     * 覆盖更新一张发票的可变列（#503）：显式 set 全部列（含 null），使可空字段能清空；
     * 按 id + claim_id 限定只改本单行，update_time 由公共字段 handler 填（ADR 0031）。
     */
    public int updateFields(ExpenseInvoice invoice) {
        LambdaUpdateWrapper<ExpenseInvoice> update = new LambdaUpdateWrapper<>();
        update.eq(ExpenseInvoice::getId, invoice.getId())
                .eq(ExpenseInvoice::getClaimId, invoice.getClaimId())
                .set(ExpenseInvoice::getInvoiceNo, invoice.getInvoiceNo())
                .set(ExpenseInvoice::getInvoiceCode, invoice.getInvoiceCode())
                .set(ExpenseInvoice::getAmount, invoice.getAmount())
                .set(ExpenseInvoice::getInvoiceDate, invoice.getInvoiceDate())
                .set(ExpenseInvoice::getRemark, invoice.getRemark())
                .set(ExpenseInvoice::getSortNo, invoice.getSortNo());
        return baseMapper.update(new ExpenseInvoice(), update);
    }
}
