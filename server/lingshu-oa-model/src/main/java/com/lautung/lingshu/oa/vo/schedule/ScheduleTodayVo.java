package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 工作台「今日日程」（#390，ADR 0080 §6）：当日个人/已接受/待确认日程 + 待确认受邀列表。
 *
 * <p>不做站内消息中心与提醒推送，受邀响应就在这张卡片与「我的日程」顶部直接处理。
 */
@Data
@Schema(description = "工作台今日日程")
public class ScheduleTodayVo {

    @Schema(description = "日期")
    private LocalDate date;

    @Schema(description = "今日日程（本人组织或受邀，按开始时间升序）")
    private List<ScheduleEventVo> events = new ArrayList<>();

    @Schema(description = "待确认受邀（不限于今天：任何尚未响应的邀请）")
    private List<ScheduleEventVo> pendingInvites = new ArrayList<>();
}
