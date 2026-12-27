package com.lautung.lingshu.oa.vo.schedule;

import com.lautung.lingshu.oa.model.schedule.MeetingBookingStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Positive;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会议室预约台账筛选（#389，ADR 0080 §6）：后台按五档 {@code DataScope} 读，永不出现草稿
 * （本域没有草稿态）。
 */
@Data
@Schema(description = "预约台账查询")
public class MeetingBookingQueryVo {

    @Schema(description = "状态（1/2/-1/-2/-3；缺省全部）")
    private Integer status;

    @Positive(message = "会议室不存在")
    @Schema(description = "会议室 id")
    private Long roomId;

    @Schema(description = "开始时间起（按预约开始时间）")
    private LocalDateTime beginTime;

    @Schema(description = "开始时间止")
    private LocalDateTime endTime;

    @AssertTrue(message = "预约状态不合法")
    @Schema(hidden = true)
    public boolean isStatusValid() {
        return status == null || MeetingBookingStatus.fromCode(status) != null;
    }

    @AssertTrue(message = "结束时间不能早于开始时间")
    @Schema(hidden = true)
    public boolean isTimeRangeValid() {
        return beginTime == null || endTime == null || !endTime.isBefore(beginTime);
    }
}
