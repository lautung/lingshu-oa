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

    /**
     * 「30 天内到期」窗口天数（ADR 0071 §劳动合同）：员工列表角标、统计卡、合同页筛选与
     * 单据提交前的合同提醒共用这一个口径，改窗口只改这里。
     */
    public static final int EXPIRING_DAYS = 30;

    /** 固定期限。 */
    public static final int TYPE_FIXED_TERM = 1;

    /** 无固定期限（{@code end_date} 为空）。 */
    public static final int TYPE_OPEN_ENDED = 2;

    /** 实习。 */
    public static final int TYPE_INTERNSHIP = 3;

    /** 劳务。 */
    public static final int TYPE_LABOR = 4;

    /** 生效。 */
    public static final int STATUS_ACTIVE = 1;

    /** 已续签（被续签动作替换下来的旧行）。 */
    public static final int STATUS_RENEWED = 2;

    /** 已终止（提前结束）。 */
    public static final int STATUS_TERMINATED = 3;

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
