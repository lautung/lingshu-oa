package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 合同页的员工只读候选（#378）：新增合同时选员工；只判合同页授予，不另要员工页。
 */
@Data
@Schema(description = "合同页员工候选")
public class HrContractEmployeeOptionVo {

    @Schema(description = "员工档案 id")
    private Long id;

    @Schema(description = "工号")
    private String employeeNo;

    @Schema(description = "姓名")
    private String name;
}
