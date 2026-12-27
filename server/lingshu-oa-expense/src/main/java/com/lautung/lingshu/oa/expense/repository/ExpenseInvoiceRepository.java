package com.lautung.lingshu.oa.expense.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.expense.mapper.ExpenseInvoiceMapper;
import com.lautung.lingshu.oa.model.expense.ExpenseInvoice;
import org.springframework.stereotype.Repository;

import java.util.List;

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
