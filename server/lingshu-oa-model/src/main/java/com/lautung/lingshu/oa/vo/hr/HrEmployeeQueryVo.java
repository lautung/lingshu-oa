package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 员工档案查询条件（#377/#378，ADR 0071）：关键字（工号/姓名/手机）、部门子树与状态。
 *
 * <p>状态三档：{@code 1} 在职、{@code 0} 离职、{@code 2} 派生「待入职」
 * （{@code status=1 AND hire_date > CURRENT_DATE}，不落第三态）。
 * 合同提醒筛选（#378）：{@code contractExpiring=true} 只列有 30 天内到期生效合同的档案；
 * {@code contractExpired=true} 只列有已到期生效合同的档案。两者同受五档数据范围约束。
 */
@Data
@Schema(description = "员工档案查询条件")
public class HrEmployeeQueryVo {

    @Schema(description = "关键字：工号/姓名/手机，包含匹配")
    private String keyword;

    @Schema(description = "部门 id（含下级）")
    private Long deptId;

    @Schema(description = "状态（1 在职 / 0 离职 / 2 待入职）")
    private Integer status;

    @Schema(description = "只列有 30 天内到期生效合同的档案")
    private Boolean contractExpiring;

    @Schema(description = "只列有已到期生效合同的档案")
    private Boolean contractExpired;
}
