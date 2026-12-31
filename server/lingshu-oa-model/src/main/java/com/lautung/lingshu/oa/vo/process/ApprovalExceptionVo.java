package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;

/**
 * 审批异常清单行（#602，P4b）：可核实异常（处理人账号停用/人员不存在/任务无人可审）
 * 与无人可审阻断节点。默认只暴露定位、原因与处理人信息，不含审批正文与附件。
 */
@Data
@Schema(description = "审批异常清单行")
public class ApprovalExceptionVo {

    @Schema(description = "阻断记录 id（仅 NO_APPROVER_BLOCKED 行有值）")
    private Long id;

    @Schema(description = "审批 id（发起阶段阻断为空）")
    private Long processId;

    @Schema(description = "审批编号")
    private String processCode;

    @Schema(description = "审批标题")
    private String title;

    @Schema(description = "申请人 id")
    private Long applicantId;

    @Schema(description = "申请人姓名")
    private String applicantName;

    @Schema(description = "审批模板版本 id")
    private Long processTemplateId;

    @Schema(description = "审批模板名称")
    private String processTemplateName;

    @Schema(description = "异常类型：HANDLER_DISABLED/HANDLER_MISSING/HANDLER_UNAVAILABLE/NO_APPROVER_BLOCKED")
    private String exceptionType;

    @Schema(description = "阶段：START 发起阻断 / MIDWAY 中途阻断 / TASK 已创建任务")
    private String phase;

    @Schema(description = "任务标识（引擎任务 id 或加签任务 id；阻断行为空）")
    private String taskId;

    @Schema(description = "任务来源：ENGINE 引擎任务 / ADD_SIGN 加签任务；阻断行为空")
    private String taskKind;

    @Schema(description = "节点 id（阻断行有值；任务行可为空）")
    private String nodeId;

    @Schema(description = "节点展示名")
    private String nodeName;

    @Schema(description = "异常处理人用户 id（人员不存在时为空）")
    private Long handlerUserId;

    @Schema(description = "异常处理人用户名")
    private String handlerUsername;

    @Schema(description = "异常处理人姓名（人员不存在时退回用户名）")
    private String handlerName;

    @Schema(description = "异常/阻塞原因")
    private String reason;

    @Schema(description = "是否允许受限改派（仅可核实异常且未完成的任务为 true）")
    private Boolean reassignable;

    @Schema(description = "发生/最近更新时间")
    private Date occurredAt;
}
