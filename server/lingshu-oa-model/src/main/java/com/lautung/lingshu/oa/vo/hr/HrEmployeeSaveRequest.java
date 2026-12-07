package com.lautung.lingshu.oa.vo.hr;

import com.lautung.lingshu.oa.model.hr.HrEmployee;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 新建员工档案（#377，ADR 0071）：只创建、不带主键；工号由服务端递增生成，不接受手填。
 * 必填：姓名/手机/入职日期/部门/主岗位；绑定账号可选。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "新建员工档案")
public class HrEmployeeSaveRequest extends HrEmployeeRequest {

    @Override
    @NotBlank(message = "姓名不能为空")
    public String getName() {
        return super.getName();
    }

    @Override
    @NotBlank(message = "手机号不能为空")
    public String getPhone() {
        return super.getPhone();
    }

    @Override
    @NotNull(message = "入职日期不能为空")
    public java.time.LocalDate getHireDate() {
        return super.getHireDate();
    }

    @Override
    @NotNull(message = "部门不能为空")
    public Long getDeptId() {
        return super.getDeptId();
    }

    @Override
    @NotNull(message = "主岗位不能为空")
    public Long getPostId() {
        return super.getPostId();
    }

    /** 落库骨架：工号与状态由 service 填，这里只覆盖可写字段。 */
    public HrEmployee toEntity() {
        HrEmployee employee = new HrEmployee();
        employee.setUserId(getUserId());
        employee.setName(getName());
        employee.setPhone(getPhone());
        employee.setGender(getGender() == null ? 0 : getGender());
        employee.setBirthday(getBirthday());
        employee.setIdCard(blankToNull(getIdCard()));
        employee.setEmergencyContactName(blankToNull(getEmergencyContactName()));
        employee.setEmergencyContactPhone(blankToNull(getEmergencyContactPhone()));
        employee.setDeptId(getDeptId());
        employee.setPostId(getPostId());
        employee.setLeaderId(getLeaderId());
        employee.setHireDate(getHireDate());
        employee.setStatus(HrEmployee.STATUS_ACTIVE);
        employee.setRemark(getRemark() == null ? "" : getRemark().trim());
        return employee;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
