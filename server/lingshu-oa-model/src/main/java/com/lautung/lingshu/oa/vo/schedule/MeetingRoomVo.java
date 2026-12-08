package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalTime;

/**
 * 会议室视图（#389，ADR 0080 §3）：主数据 + 派生展示字段。
 *
 * <p>{@code status} 是启停位（1 启用 / 0 停用），与预约状态无关；停用后既有预约仍展示。
 */
@Data
@Schema(description = "会议室")
public class MeetingRoomVo {

    @Schema(description = "会议室 id")
    private Long id;

    @Schema(description = "名称")
    private String name;

    @Schema(description = "位置/楼层")
    private String location;

    @Schema(description = "容纳人数")
    private Integer capacity;

    @Schema(description = "设备说明")
    private String equipment;

    @Schema(description = "开放开始时刻（null 表示全天）")
    private LocalTime openStart;

    @Schema(description = "开放结束时刻（null 表示全天）")
    private LocalTime openEnd;

    @Schema(description = "是否需审批（0 免审 / 1 需审批）")
    private Integer needApproval;

    @Schema(description = "状态（1 启用 / 0 停用）")
    private Integer status;

    @Schema(description = "排序")
    private Integer sortOrder;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "是否已有过预约（有过则只停用不删除）")
    private Boolean hasBookings;
}
