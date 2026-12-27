package com.lautung.lingshu.oa.expense.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.expense.mapper.ExpenseClaimItemMapper;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimItem;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 报销费用明细持久化入口（#452，ADR 0086）：按单读与发票引用解除收在这里，
 * service/application 不再构造 Wrapper。
 */
@Repository
public class ExpenseClaimItemRepository
        extends CrudRepository<ExpenseClaimItemMapper, ExpenseClaimItem> {

    /** 某单全部费用明细，按 {@code sort_no}、{@code id} 升序。 */
    public List<ExpenseClaimItem> listByClaimId(Long claimId) {
        return baseMapper.selectList(new LambdaQueryWrapper<ExpenseClaimItem>()
                .eq(ExpenseClaimItem::getClaimId, claimId)
                .orderByAsc(ExpenseClaimItem::getSortNo)
                .orderByAsc(ExpenseClaimItem::getId));
    }

    /** 解除某单明细与发票的引用（{@code invoice_id} 置空，update_time 由 handler 刷新）。 */
    public void detachFromInvoices(Long claimId) {
        baseMapper.update(new ExpenseClaimItem(), new LambdaUpdateWrapper<ExpenseClaimItem>()
                .eq(ExpenseClaimItem::getClaimId, claimId)
                .isNotNull(ExpenseClaimItem::getInvoiceId)
                .set(ExpenseClaimItem::getInvoiceId, null));
    }
}
