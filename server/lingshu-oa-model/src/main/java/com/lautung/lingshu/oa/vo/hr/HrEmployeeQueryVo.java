package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 员工档案查询条件（#377，ADR 0071）：关键字（工号/姓名/手机）、部门子树与状态。
 *
 * <p>状态三档：{@code 1} 在职、{@code 0} 离职、{@code 2} 派生「待入职」
 * （{@code status=1 AND hire_date > CURRENT_DATE}，不落第三态）。合同到期筛选参数本票只预留，
 * 合同表落地（#378）后再生效——传了也不改变结果，避免页面出现看似可用却不生效的筛选项。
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

    @Schema(description = "合同 30 天内到期筛选（本票预留）")
    private Boolean contractExpiring;
}
