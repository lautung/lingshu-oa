package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 受限改派请求（#602，P4b）：仅可核实异常（处理人账号停用/人员不存在等）且未完成的任务可改派，
 * 原因必填。
 */
@Data
@Schema(description = "审批异常受限改派请求")
public class ApprovalExceptionReassignRequest {

    public static final int MAX_REASON_LENGTH = 200;

    @NotNull(message = "审批标识不能为空")
    @Schema(description = "审批 id")
    private Long processId;

    @NotBlank(message = "待办任务标识不能为空")
    @Schema(description = "待办任务标识（引擎任务 id 或加签任务 id）")
    private String taskId;

    @NotNull(message = "改派目标不能为空")
    @Schema(description = "新处理人用户 id（启用用户，不能是申请人/操作人/原处理人）")
    private Long targetUserId;

    @NotBlank(message = "改派原因不能为空")
    @Size(max = MAX_REASON_LENGTH, message = "改派原因过长")
    @Schema(description = "改派原因（必填，最多 200 字）")
    private String reason;
}
