package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 员工统计卡（#377，ADR 0071）：在职 / 待入职（在职且入职日期在未来）/ 30 天内合同到期。
 * 与列表同一份数据范围；合同提醒本票恒 0（合同表落地后由 #378 联动）。
 */
@Data
@Schema(description = "员工档案统计")
public class HrEmployeeStatsVo {

    @Schema(description = "在职人数")
    private Integer onboard;

    @Schema(description = "待入职人数（在职且入职日期在未来）")
    private Integer pendingOnboard;

    @Schema(description = "30 天内合同到期人数（本票占位）")
    private Integer contractExpiring;
}
