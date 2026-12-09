package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 我的报销单列表筛选（#384，ADR 0072）：按状态档可选过滤；不按人过滤——构造上只读本人。
 */
@Data
@Schema(description = "我的报销单查询")
public class ExpenseClaimQueryVo {

    @Schema(description = "状态（0 草稿 / 1 审批中 / 2 通过 / -1 拒绝 / -2 撤回；缺省全部）")
    private Integer status;
}
