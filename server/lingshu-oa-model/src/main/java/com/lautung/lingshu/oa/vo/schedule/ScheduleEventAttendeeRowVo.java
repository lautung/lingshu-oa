package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 受邀人行读投影（#390）：在 {@link ScheduleAttendeeVo} 上补 {@code eventId}，
 * 供一批日程的受邀人批量装配（一行 = 一个事件的一个人）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "日程受邀人行")
public class ScheduleEventAttendeeRowVo extends ScheduleAttendeeVo {

    @Schema(description = "日程 id")
    private Long eventId;
}
