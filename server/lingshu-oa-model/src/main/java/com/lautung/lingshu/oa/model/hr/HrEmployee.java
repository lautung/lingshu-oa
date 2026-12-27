package com.lautung.lingshu.oa.model.hr;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.time.LocalDate;

/**
 * 员工档案（#376，ADR 0071）：一个人的人事主数据，可关联账号也可无账号（待入职/已离职）。
 *
 * <p>{@code deptId} + {@code postId} 是「有档案员工」任职的唯一真相；档案保存/调岗通过时
 * 同事务把 {@code sys_user.dept_id} 与 {@code sys_user_post} 覆盖为这里的值。
 * 岗位是单值主岗位。状态只有在职/离职，待入职由未来 {@code hireDate} 派生，不落第三态。
 * 主档只存当前值，历史全在 {@link HrEmployeeChange}。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "员工档案")
@TableName("hr_employee")
public class HrEmployee extends BaseEntity {

    /** 在职（ADR 0071：只有在职/离职两态，待入职由未来 hireDate 派生，不落第三态）。 */
    public static final int STATUS_ACTIVE = 1;

    /** 离职。 */
    public static final int STATUS_RESIGNED = 0;

    private static final long serialVersionUID = 1L;

    @Schema(description = "工号（系统生成 EMP0001 递增，不可手改）")
    @TableField("employee_no")
    private String employeeNo;

    @Schema(description = "关联账号 id（sys_user.id），可空且唯一")
    @TableField("user_id")
    private Long userId;

    @Schema(description = "姓名")
    @TableField("name")
    private String name;

    @ToString.Exclude
    @Schema(description = "手机")
    @TableField("phone")
    private String phone;

    @Schema(description = "性别（0 未知 / 1 男 / 2 女）")
    @TableField("gender")
    private Integer gender;

    @Schema(description = "生日")
    @TableField("birthday")
    private LocalDate birthday;

    @ToString.Exclude
    @Schema(description = "身份证号（填写时 18 位且唯一）")
    @TableField("id_card")
    private String idCard;

    @ToString.Exclude
    @Schema(description = "紧急联系人姓名（与电话成对）")
    @TableField("emergency_contact_name")
    private String emergencyContactName;

    @ToString.Exclude
    @Schema(description = "紧急联系人电话（与姓名成对）")
    @TableField("emergency_contact_phone")
    private String emergencyContactPhone;

    @Schema(description = "部门 id")
    @TableField("dept_id")
    private Long deptId;

    @Schema(description = "主岗位 id（单值）")
    @TableField("post_id")
    private Long postId;

    @Schema(description = "直属上级（hr_employee.id 自关联，仅展示）")
    @TableField("leader_id")
    private Long leaderId;

    @Schema(description = "入职日期")
    @TableField("hire_date")
    private LocalDate hireDate;

    @Schema(description = "最近一次离职日期；在职时为空")
    @TableField("leave_date")
    private LocalDate leaveDate;

    @Schema(description = "状态（1 在职 / 0 离职）")
    @TableField("status")
    private Integer status;

    @Schema(description = "备注")
    @TableField("remark")
    private String remark;
}
