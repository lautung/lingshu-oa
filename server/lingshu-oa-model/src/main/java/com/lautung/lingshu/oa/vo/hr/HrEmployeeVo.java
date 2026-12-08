package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 员工档案行/详情（#377，ADR 0071）：列表与详情共用一份投影。
 *
 * <p>三个派生布尔在读取时算，不落库：{@code pendingOnboard} 由未来 {@code hireDate} 推导
 * （{@code status=1 AND hire_date > 今天}），{@code accountBound} 由 {@code userId} 推导，
 * {@code contractExpiring} 由生效合同的 {@code endDate} 落在 30 天内推导（#378）。
 */
@Data
@Schema(description = "员工档案")
public class HrEmployeeVo {

    @Schema(description = "员工档案 id")
    private Long id;

    @Schema(description = "工号（系统生成，不可手改）")
    private String employeeNo;

    @Schema(description = "关联账号 id")
    private Long userId;

    @Schema(description = "关联账号用户名")
    private String username;

    @Schema(description = "姓名")
    private String name;

    @Schema(description = "手机")
    private String phone;

    @Schema(description = "性别（0 未知 / 1 男 / 2 女）")
    private Integer gender;

    @Schema(description = "生日")
    private LocalDate birthday;

    @Schema(description = "身份证号")
    private String idCard;

    @Schema(description = "紧急联系人姓名")
    private String emergencyContactName;

    @Schema(description = "紧急联系人电话")
    private String emergencyContactPhone;

    @Schema(description = "部门 id")
    private Long deptId;

    @Schema(description = "部门名称")
    private String deptName;

    @Schema(description = "主岗位 id")
    private Long postId;

    @Schema(description = "主岗位名称")
    private String postName;

    @Schema(description = "直属上级 id")
    private Long leaderId;

    @Schema(description = "直属上级姓名")
    private String leaderName;

    @Schema(description = "入职日期")
    private LocalDate hireDate;

    @Schema(description = "最近一次离职日期；在职时为空")
    private LocalDate leaveDate;

    @Schema(description = "状态（1 在职 / 0 离职）")
    private Integer status;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "是否有 30 天内到期的生效合同（列表角标，服务端按同口径算出）")
    private Boolean contractExpiring;

    @Schema(description = "该员工的调岗单（详情带审批摘要；列表读不填）")
    private java.util.List<HrTransferVo> transfers;

    @Schema(description = "该员工的离职单（详情带审批摘要；列表读不填）")
    private java.util.List<HrResignVo> resigns;

    /** 派生的「待入职」：在职且入职日期在未来。 */
    public Boolean getPendingOnboard() {
        return status != null && status == 1
                && hireDate != null && hireDate.isAfter(LocalDate.now());
    }

    /** 是否已绑定账号。 */
    public Boolean getAccountBound() {
        return userId != null;
    }
}
