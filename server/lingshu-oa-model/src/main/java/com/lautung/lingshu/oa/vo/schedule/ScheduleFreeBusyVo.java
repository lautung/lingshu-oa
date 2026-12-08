package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 同事忙闲（#390，ADR 0080 §2）：只给「忙」的时段，标题按可见性脱敏。
 *
 * <p>计入忙碌的只有「本人为组织者」或「本人已接受」且 {@code visibility != 0} 的未取消日程；
 * {@code visibility = 0} 完全隐身，{@code visibility = 1} 对旁观者只给时段不给标题，
 * {@code visibility = 2} 给标题。
 */
@Data
@Schema(description = "同事忙闲")
public class ScheduleFreeBusyVo {

    @Schema(description = "被查用户 id")
    private Long userId;

    @Schema(description = "被查用户展示名")
    private String displayName;

    @Schema(description = "忙碌时段（按开始时间升序）")
    private List<BusySlot> busy = new ArrayList<>();

    /** 一个忙碌时段；{@code title} 为 null 表示对当前查看者脱敏。 */
    @Data
    @Schema(description = "忙碌时段")
    public static class BusySlot {

        @Schema(description = "日程 id")
        private Long eventId;

        @Schema(description = "开始时间")
        private LocalDateTime startTime;

        @Schema(description = "结束时间")
        private LocalDateTime endTime;

        @Schema(description = "是否全天")
        private Integer allDay;

        @Schema(description = "标题（null 表示对当前查看者脱敏）")
        private String title;
    }
}
