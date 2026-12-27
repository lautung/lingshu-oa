package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * 员工档案写请求的公共核心（#377，ADR 0071）：Save/Update/Rehire 三半共享字段。
 * 必填由壳上的 Bean Validation 声明，跨字段规则（身份证格式/唯一、性别值域、成对联系人、
 * 直属上级在职、账号可绑定）在 service 里做命名拒绝（201）。
 */
@Data
public abstract class HrEmployeeRequest {

    @Size(max = 20, message = "姓名过长")
    @Schema(description = "姓名")
    private String name;

    @Size(max = 20, message = "手机过长")
    @Schema(description = "手机")
    private String phone;

    @Schema(description = "性别（0 未知 / 1 男 / 2 女）")
    private Integer gender;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @Schema(description = "生日")
    private LocalDate birthday;

    @Size(max = 18, message = "身份证号过长")
    @Schema(description = "身份证号（18 位，填写时唯一）")
    private String idCard;

    @Size(max = 20, message = "紧急联系人姓名过长")
    @Schema(description = "紧急联系人姓名（与电话成对）")
    private String emergencyContactName;

    @Size(max = 20, message = "紧急联系人电话过长")
    @Schema(description = "紧急联系人电话（与姓名成对）")
    private String emergencyContactPhone;

    @Schema(description = "部门 id")
    private Long deptId;

    @Schema(description = "主岗位 id（单值）")
    private Long postId;

    @Schema(description = "直属上级（hr_employee.id，仅展示）")
    private Long leaderId;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @Schema(description = "入职日期")
    private LocalDate hireDate;

    @Size(max = 255, message = "备注过长")
    @Schema(description = "备注")
    private String remark;

    @Schema(description = "绑定账号 id（可空；修改时省略保留原绑定，显式 null 清空）")
    private Long userId;
}
