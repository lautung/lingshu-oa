package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 会议室修改（#389，ADR 0034）：在新增形状上补主键，只用于 update。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "修改会议室")
public class MeetingRoomUpdateRequest extends MeetingRoomSaveRequest {

    @NotNull(message = "会议室 id 不能为空")
    @Positive(message = "会议室不存在")
    @Schema(description = "会议室 id")
    private Long id;
}
