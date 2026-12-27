package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 会议纪要（#390，ADR 0080 §2）：轻量文本 + 可选预留文档 id（不建外键、不跨模块强事务）。
 * 组织者与已接受的受邀人都能补；已拒绝/待确认的受邀人不能。
 */
@Data
@Schema(description = "保存会议纪要")
public class ScheduleMinutesRequest {

    @Size(max = 2000, message = "会议纪要不能超过 2000 个字符")
    @Schema(description = "会议纪要摘要")
    private String summary;

    @Positive(message = "纪要文档 id 不合法")
    @Schema(description = "预留关联知识库文档 id（可空）")
    private Long minutesDocId;
}
