package com.lautung.lingshu.oa.expense.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import org.apache.ibatis.annotations.Mapper;

/** 报销单头（#383，ADR 0072）：基础 CRUD；列表/范围查询与统计走 XML。 */
@Mapper
public interface ExpenseClaimMapper extends BaseMapper<ExpenseClaim> {
}
