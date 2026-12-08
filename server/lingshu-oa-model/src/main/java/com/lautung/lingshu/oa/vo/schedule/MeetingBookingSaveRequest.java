package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会议室预约创建（#389，ADR 0080 §4）：无草稿态，提交即占坑。
 *
 * <p>{@code idempotencyKey} 只在需要审批时使用（免审直入已生效，没有审批可重放）；
 * 但为保证「同一次点击」在重试时不重复占坑，客户端每次尝试都带一个新键，
 * 服务端在需要审批的路径上按它去重。
 */
@Data
@Schema(description = "创建会议室预约")
public class MeetingBookingSaveRequest {

    @NotNull(message = "会议室不能为空")
    @Schema(description = "会议室 id")
    private Long roomId;

    @Schema(description = "关联日程 id（可空）")
    private Long eventId;

    @NotBlank(message = "预约主题不能为空")
    @Size(max = 100, message = "预约主题不能超过 100 个字符")
    @Schema(description = "预约主题")
    private String subject;

    @NotNull(message = "开始时间不能为空")
    @Schema(description = "开始时间（同一自然日内）")
    private LocalDateTime startTime;

    @NotNull(message = "结束时间不能为空")
    @Schema(description = "结束时间")
    private LocalDateTime endTime;

    @Size(max = 255, message = "备注不能超过 255 个字符")
    @Schema(description = "备注")
    private String remark;

    @NotBlank(message = "提交标识不能为空")
    @Size(max = 64, message = "提交标识过长")
    @Schema(description = "客户端生成的提交标识（需审批时同键重放返回原审批）")
    private String idempotencyKey;
}
