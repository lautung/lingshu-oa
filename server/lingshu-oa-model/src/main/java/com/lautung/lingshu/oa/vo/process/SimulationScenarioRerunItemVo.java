package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 批量重跑单项结果（#605）：输出本次运行路径、与重跑前基准的差异及是否变化。
 */
@Data
@Schema(description = "模拟场景批量重跑单项结果")
public class SimulationScenarioRerunItemVo {

    @Schema(description = "场景 id")
    private Long scenarioId;

    @Schema(description = "场景名称")
    private String name;

    @Schema(description = "模拟申请人 id")
    private Long applicantId;

    @Schema(description = "模拟申请人姓名（数据范围内才返回）")
    private String applicantName;

    @Schema(description = "模拟申请人部门名称（数据范围内才返回）")
    private String applicantDeptName;

    @Schema(description = "本次运行是否成功")
    private boolean success;

    @Schema(description = "本次运行失败或场景无法执行的原因")
    private String error;

    @Schema(description = "本次运行记录 id（模拟记录已落库时返回）")
    private Long runId;

    @Schema(description = "本次运行内容指纹")
    private String contentFingerprint;

    @Schema(description = "重跑前基准内容指纹")
    private String previousContentFingerprint;

    @Schema(description = "内容指纹是否变化")
    private boolean contentFingerprintChanged;

    @Schema(description = "重跑前基准是否成功")
    private Boolean previousSuccess;

    @Schema(description = "重跑前基准失败原因")
    private String previousError;

    @Schema(description = "路径是否发生变化")
    private boolean changed;

    @Schema(description = "与重跑前基准的路径差异")
    private SimulationScenarioDiffVo diff;

    @Schema(description = "本次运行结果（完整路径与审批人）")
    private SimulationRunVo result;
}
