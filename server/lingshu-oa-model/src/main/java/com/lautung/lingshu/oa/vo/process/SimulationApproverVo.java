package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 模拟预计审批人（#581）：按操作者数据范围展示，范围外只回 visible=false 不回身份信息。
 */
@Data
@Schema(description = "模拟预计审批人")
public class SimulationApproverVo {

    @Schema(description = "是否在操作者可见范围内")
    private boolean visible;

    @Schema(description = "用户 id（不可见时不返回）")
    private Long id;

    @Schema(description = "用户名（不可见时不返回）")
    private String username;

    @Schema(description = "姓名（不可见时不返回）")
    private String name;
}
