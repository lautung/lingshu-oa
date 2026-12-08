package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * 再入职（#377，ADR 0071）：只改任职起点与组织归属——入职日期/部门/主岗位/直属上级。
 * 工号复用原档案、不自动启用关联账号、写一条新的「入职」异动。
 */
@Data
@Schema(description = "员工再入职")
public class HrEmployeeRehireRequest {

    @NotNull(message = "入职日期不能为空")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @Schema(description = "新的入职日期")
    private LocalDate hireDate;

    @NotNull(message = "部门不能为空")
    @Schema(description = "再入职部门 id")
    private Long deptId;

    @NotNull(message = "主岗位不能为空")
    @Schema(description = "再入职主岗位 id")
    private Long postId;

    @Schema(description = "直属上级（hr_employee.id）")
    private Long leaderId;

    @Size(max = 255, message = "备注过长")
    @Schema(description = "备注")
    private String remark;
}
