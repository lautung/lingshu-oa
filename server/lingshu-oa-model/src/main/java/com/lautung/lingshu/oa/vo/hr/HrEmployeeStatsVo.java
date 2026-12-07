package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 员工统计卡（#377/#378，ADR 0071）：在职 / 待入职（在职且入职日期在未来）/
 * 30 天内合同到期 / 已到期。四项与列表同一份数据范围。
 *
 * <p>合同两项按「生效合同行数」计：30 天内到期 = {@code status=1 AND end_date BETWEEN 今天 AND 今天+30}；
 * 已到期 = {@code status=1 AND end_date < 今天}。已续签/已终止的历史行不计。
 */
@Data
@Schema(description = "员工档案统计")
public class HrEmployeeStatsVo {

    @Schema(description = "在职人数")
    private Integer onboard;

    @Schema(description = "待入职人数（在职且入职日期在未来）")
    private Integer pendingOnboard;

    @Schema(description = "30 天内到期合同数")
    private Integer contractExpiring;

    @Schema(description = "已到期合同数")
    private Integer contractExpired;
}
