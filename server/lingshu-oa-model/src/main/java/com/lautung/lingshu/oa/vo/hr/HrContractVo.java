package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 劳动合同行/详情（#378，ADR 0071）：列表与详情共用投影，并带员工当前部门/账号快照。
 *
 * <p>「已到期 / 30 天内到期」是读取时按 {@code endDate} 与今天推导的派生值，不落状态；
 * 前端按同一口径渲染标签与剩余天数。
 */
@Data
@Schema(description = "劳动合同")
public class HrContractVo {

    @Schema(description = "合同 id")
    private Long id;

    @Schema(description = "员工档案 id")
    private Long employeeId;

    @Schema(description = "员工工号")
    private String employeeNo;

    @Schema(description = "员工姓名")
    private String employeeName;

    @Schema(description = "员工账号 id（数据范围「本人」列）")
    private Long userId;

    @Schema(description = "员工当前部门 id")
    private Long deptId;

    @Schema(description = "员工当前部门名称")
    private String deptName;

    @Schema(description = "合同类型（1 固定期限 / 2 无固定期限 / 3 实习 / 4 劳务）")
    private Integer contractType;

    @Schema(description = "开始日期")
    private LocalDate startDate;

    @Schema(description = "结束日期（无固定期限为空）")
    private LocalDate endDate;

    @Schema(description = "签订日期")
    private LocalDate signedDate;

    @Schema(description = "状态（1 生效 / 2 已续签 / 3 已终止）")
    private Integer status;

    @Schema(description = "备注")
    private String remark;
}
