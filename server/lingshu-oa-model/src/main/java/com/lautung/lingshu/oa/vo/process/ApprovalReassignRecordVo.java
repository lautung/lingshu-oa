package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;

/**
 * 审批异常改派留痕行（#602，P4b）：记录原处理人、新处理人、操作者、时间与必填原因。
 */
@Data
@Schema(description = "审批异常改派留痕行")
public class ApprovalReassignRecordVo {

    @Schema(description = "账本记录 id")
    private Long id;

    @Schema(description = "审批 id")
    private Long processId;

    @Schema(description = "审批编号")
    private String processCode;

    @Schema(description = "审批标题")
    private String title;

    @Schema(description = "申请人 id")
    private Long applicantId;

    @Schema(description = "申请人姓名")
    private String applicantName;

    @Schema(description = "原处理人用户 id")
    private Long previousUserId;

    @Schema(description = "原处理人姓名")
    private String previousUserName;

    @Schema(description = "新处理人用户 id")
    private Long targetUserId;

    @Schema(description = "新处理人姓名")
    private String targetUserName;

    @Schema(description = "操作者用户 id")
    private Long operateUserId;

    @Schema(description = "操作者姓名")
    private String operateUser;

    @Schema(description = "改派原因")
    private String reason;

    @Schema(description = "账本文案")
    private String description;

    @Schema(description = "操作时间")
    private Date createTime;
}
