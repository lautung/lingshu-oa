package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 模拟可选申请人（#581）：按操作者数据范围过滤后的启用用户选项。
 */
@Data
@Schema(description = "模拟可选申请人")
public class SimulationApplicantVo {

    @Schema(description = "用户 id")
    private Long id;

    @Schema(description = "用户名")
    private String username;

    @Schema(description = "姓名")
    private String name;

    @Schema(description = "所属部门 id")
    private Long deptId;

    @Schema(description = "所属部门名称")
    private String deptName;
}
