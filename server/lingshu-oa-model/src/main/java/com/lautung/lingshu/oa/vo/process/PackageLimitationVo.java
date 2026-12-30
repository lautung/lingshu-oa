package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 可视化设计器的一条表达限制（#610）。 */
@Data
@Schema(description = "可视化设计器表达限制")
public class PackageLimitationVo {

    @Schema(description = "稳定标识")
    private String code;

    @Schema(description = "可读说明")
    private String message;
}
