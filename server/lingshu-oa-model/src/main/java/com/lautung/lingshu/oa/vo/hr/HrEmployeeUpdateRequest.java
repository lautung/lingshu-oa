package com.lautung.lingshu.oa.vo.hr;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.Setter;

/**
 * 修改员工档案（#377，ADR 0071）：工号只读（请求体里没有该字段，带了也不生效）；
 * 主档字段按完整表单覆盖，含补绑账号；部门/主岗位/新绑账号变更同时镜像到 {@code sys_user}。
 * 仅当请求体显式包含 {@code userId}（含 {@code null}）时才更新/清空绑定账号，省略时保留旧值（#500）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "修改员工档案")
public class HrEmployeeUpdateRequest extends HrEmployeeRequest {

    @NotNull(message = "员工档案不能为空")
    @Schema(description = "员工档案 id")
    private Long id;

    @JsonIgnore
    @Schema(hidden = true)
    @Setter(AccessLevel.NONE)
    private boolean userIdSpecified;

    @Override
    public void setUserId(Long userId) {
        super.setUserId(userId);
        this.userIdSpecified = true;
    }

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
}
