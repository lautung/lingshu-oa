package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * 人事异动台账查询条件（#379，ADR 0071 §异动）：员工关键字、异动类型、部门子树与生效日期区间。
 *
 * <p>异动页只读、无按钮点；五档数据范围落 {@code hr_employee_change.dept_id}
 * （生效后的部门快照）与 {@code user_id}（员工账号快照）。
 */
@Data
@Schema(description = "人事异动查询条件")
public class HrChangeQueryVo {

    @Schema(description = "关键字：员工工号/姓名，包含匹配")
    private String keyword;

    @Schema(description = "异动类型（1 入职 / 2 调岗 / 3 离职 / 9 其他）")
    private Integer changeType;

    @Schema(description = "部门 id（含下级，按生效后部门快照）")
    private Long deptId;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @Schema(description = "生效日期起（含）")
    private LocalDate beginDate;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @Schema(description = "生效日期止（含）")
    private LocalDate endDate;
}
