package com.lautung.lingshu.oa.expense.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.expense.ExpenseInvoice;
import org.apache.ibatis.annotations.Mapper;

/** 报销发票元数据（#383，ADR 0072）。 */
@Mapper
public interface ExpenseInvoiceMapper extends BaseMapper<ExpenseInvoice> {
}
