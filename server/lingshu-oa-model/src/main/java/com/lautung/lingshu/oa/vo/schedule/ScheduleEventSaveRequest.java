package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 日程新建（#390，ADR 0080 §2/§5）：无草稿态，保存即生效。
 *
 * <p>时间按服务器本地时间、半开区间 {@code [start_time, end_time)}；{@code allDay = 1} 时
 * 服务端把起止规范成起日 {@code 00:00:00} 至止日次日 {@code 00:00:00}（跨天全天就是一次
 * 覆盖多日）。个人/会议日程允许跨天。
 *
 * <p>{@code roomId} 非空时，在同一事务里同时建日程与会议室预约（ADR 0080 §5）；需审批的
 * 会议室即使后续被拒绝/撤回，日程本身保留，只在详情提示「会议室未通过/已释放」。
 * {@code clientRequestId} 是客户端生成的提交标识：只有带会议室（可能起审批）时才必需。
 */
@Data
@Schema(description = "新建日程")
public class ScheduleEventSaveRequest {

    @Size(max = 100, message = "日程主题不能超过 100 个字符")
    @Schema(description = "主题（≤100，必填由服务层校验）")
    private String title;

    @Schema(description = "开始时间（半开区间起点）")
    private LocalDateTime startTime;

    @Schema(description = "结束时间（半开区间终点；全天时服务端规范为次日 00:00）")
    private LocalDateTime endTime;

    @Schema(description = "是否全天（0 否 / 1 是）")
    private Integer allDay;

    @Schema(description = "可见性（0 私有 / 1 仅参与者 / 2 全员公开）")
    private Integer visibility;

    @Size(max = 100, message = "地点不能超过 100 个字符")
    @Schema(description = "地点（自由文本）")
    private String location;

    @Size(max = 1000, message = "日程说明不能超过 1000 个字符")
    @Schema(description = "日程说明")
    private String description;

    @Size(max = 50, message = "单次日程受邀人不能超过 50 人")
    @Schema(description = "受邀人用户 id（不含组织者自身，服务层去重并剔除组织者）")
    private List<Long> attendeeUserIds;

    @Schema(description = "同时预约的会议室 id（可空；非空时同事务建预约）")
    private Long roomId;

    @Size(max = 64, message = "提交标识过长")
    @Schema(description = "客户端生成的提交标识（带会议室时必填）")
    private String clientRequestId;
}
