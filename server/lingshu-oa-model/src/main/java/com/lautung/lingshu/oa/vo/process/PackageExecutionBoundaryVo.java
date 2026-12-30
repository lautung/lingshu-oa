package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 结构分析与实际可执行性的边界（#610）：报告只分析流程包结构，不改变原有上传、审批人检查、
 * 发布校验及执行入口，也不判定流程包实际是否可执行。
 */
@Data
@Schema(description = "结构分析与实际可执行性边界")
public class PackageExecutionBoundaryVo {

    @Schema(description = "分析范围：STRUCTURAL（仅结构分析）")
    private String analysisScope = "STRUCTURAL";

    @Schema(description = "是否仅结构分析（不模拟上传包业务路径、不改写流程）")
    private boolean structuralAnalysisOnly = true;

    @Schema(description = "是否影响实际可执行性（恒为 false）")
    private boolean executabilityUnaffected = true;

    @Schema(description = "实际可执行性的判定依据")
    private String executabilityBasis = "ORIGINAL_UPLOAD_AND_PUBLISH_RULES";

    @Schema(description = "面向维护者的说明")
    private String note = "本报告仅分析流程包结构与可视化设计器表达限制，不模拟上传包业务路径，"
            + "也不改变实际可执行性；原有上传、审批人检查、发布校验及执行入口保持不变。";
}
