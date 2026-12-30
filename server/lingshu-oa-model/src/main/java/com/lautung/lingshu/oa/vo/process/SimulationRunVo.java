package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;
import java.util.List;

/**
 * 只读模拟运行结果（#581，ADR 0095）：关联已保存版本与内容指纹，失败时定位节点与原因。
 */
@Data
@Schema(description = "审批模板模拟运行结果")
public class SimulationRunVo {

    @Schema(description = "模拟运行记录 id")
    private Long id;

    @Schema(description = "被模拟的模板版本 id")
    private Long templateVersionId;

    @Schema(description = "模板层 id")
    private Long templateId;

    @Schema(description = "内容指纹（流程/条件/审批人/表单字段变化后失效）")
    private String contentFingerprint;

    @Schema(description = "是否成功完成路径遍历")
    private boolean success;

    @Schema(description = "失败原因")
    private String error;

    @Schema(description = "失败节点 id（如有）")
    private String errorNodeId;

    @Schema(description = "失败节点名称（如有）")
    private String errorNodeName;

    @Schema(description = "失败阶段：START（发起时阻止）/ MIDWAY（中途处理阻止）")
    private String errorPhase;

    @Schema(description = "模拟申请人 id")
    private Long applicantId;

    @Schema(description = "模拟申请人姓名")
    private String applicantName;

    @Schema(description = "模拟申请人部门 id")
    private Long applicantDeptId;

    @Schema(description = "模拟申请人部门名称")
    private String applicantDeptName;

    @Schema(description = "本次模拟使用的条件字段快照值")
    private List<SimulationFieldVo> fields;

    @Schema(description = "按执行顺序的预计路径节点")
    private List<SimulationStepVo> steps;

    @Schema(description = "风险提示（如连续同人审批）")
    private List<String> warnings;

    @Schema(description = "运行时间")
    private Date createTime;
}
