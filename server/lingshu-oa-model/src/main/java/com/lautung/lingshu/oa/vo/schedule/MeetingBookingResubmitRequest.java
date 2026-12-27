package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 会议室预约重提（#389，ADR 0080 §4）：拒绝/撤回后可改时段同单重提。
 *
 * <p>没有草稿态，所以「重提」就是 更新 + 再提交：请求形状带主键与新的提交标识。
 * 已生效（2）不可改期，只能取消原预约后新建。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "重提会议室预约")
public class MeetingBookingResubmitRequest extends MeetingBookingSaveRequest {

    @NotNull(message = "预约 id 不能为空")
    @Positive(message = "预约不存在")
    @Schema(description = "预约 id")
    private Long id;
}
