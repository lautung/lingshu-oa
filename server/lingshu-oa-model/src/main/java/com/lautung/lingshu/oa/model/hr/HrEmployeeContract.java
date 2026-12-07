package com.lautung.lingshu.oa.model.hr;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 劳动合同（#376，ADR 0071）：一合同一行，续签 = 新行 + 旧行置「已续签」。
 *
 * <p>无固定期限合同的 {@code endDate} 为空；到期由 {@code endDate} 推导，不落状态。
 * 续签/终止是 HR 记录动作，不走审批、不写异动。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "劳动合同")
@TableName("hr_employee_contract")
public class HrEmployeeContract extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "员工档案 id")
    @TableField("employee_id")
    private Long employeeId;

    @Schema(description = "合同类型（1 固定期限 / 2 无固定期限 / 3 实习 / 4 劳务）")
    @TableField("contract_type")
    private Integer contractType;

    @Schema(description = "开始日期")
    @TableField("start_date")
    private LocalDate startDate;

    @Schema(description = "结束日期（无固定期限为空）")
    @TableField("end_date")
    private LocalDate endDate;

    @Schema(description = "签订日期")
    @TableField("signed_date")
    private LocalDate signedDate;

    @Schema(description = "状态（1 生效 / 2 已续签 / 3 已终止）")
    @TableField("status")
    private Integer status;

    @Schema(description = "备注")
    @TableField("remark")
    private String remark;
}
