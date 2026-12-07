package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 劳动合同查询条件（#378，ADR 0071 §劳动合同）：员工关键字、部门子树、合同类型与状态。
 *
 * <p>状态除落库三态 {@code 1 生效 / 2 已续签 / 3 已终止} 外，还有两个派生筛选：
 * {@code 4} 已到期（{@code status=1 AND end_date < 今天}）、
 * {@code 5} 30 天内到期（{@code status=1 AND end_date BETWEEN 今天 AND 今天+30}）。
 * 到期不落状态，筛选与统计卡同口径。
 */
@Data
@Schema(description = "劳动合同查询条件")
public class HrContractQueryVo {

    @Schema(description = "关键字：员工工号/姓名/手机，包含匹配")
    private String keyword;

    @Schema(description = "员工当前部门 id（含下级）")
    private Long deptId;

    @Schema(description = "合同类型（1 固定期限 / 2 无固定期限 / 3 实习 / 4 劳务）")
    private Integer contractType;

    @Schema(description = "状态（1 生效 / 2 已续签 / 3 已终止 / 4 派生已到期 / 5 派生 30 天内到期）")
    private Integer status;
}
