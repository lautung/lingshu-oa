package com.lautung.lingshu.oa.expense.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimItem;
import org.apache.ibatis.annotations.Mapper;

/** 报销费用明细（#383，ADR 0072）。 */
@Mapper
public interface ExpenseClaimItemMapper extends BaseMapper<ExpenseClaimItem> {
}
