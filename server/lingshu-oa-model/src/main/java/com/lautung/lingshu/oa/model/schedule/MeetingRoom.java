package com.lautung.lingshu.oa.model.schedule;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalTime;

/**
 * 会议室主数据（#388，ADR 0080）：后台资源配置，不套数据范围。
 *
 * <p>开放时段 {@code open_start}/{@code open_end} 可空表示全天开放；非空时同日内且
 * {@code open_end > open_start}，预约时段必须完全落入其中。{@code need_approval = 1} 时
 * 预约要先经审批（审批中即占坑）；{@code status = 0} 停用后禁止新预约，但保留既有预约展示。
 * 有过历史预约的会议室只停用不删除。名称在存活记录里由服务层校验唯一。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "会议室")
@TableName("meeting_room")
public class MeetingRoom extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "名称（存活记录内唯一，服务层校验）")
    @TableField("name")
    private String name;

    @Schema(description = "位置/楼层")
    @TableField("location")
    private String location;

    @Schema(description = "容纳人数（正整数）")
    @TableField("capacity")
    private Integer capacity;

    @Schema(description = "设备说明（文本，不拆独立设备表）")
    @TableField("equipment")
    private String equipment;

    @Schema(description = "开放开始时刻，可空表示全天")
    @TableField("open_start")
    private LocalTime openStart;

    @Schema(description = "开放结束时刻，可空表示全天")
    @TableField("open_end")
    private LocalTime openEnd;

    @Schema(description = "是否需审批（0 免审直效 / 1 需审批）")
    @TableField("need_approval")
    private Integer needApproval;

    @Schema(description = "状态（1 启用 / 0 停用）")
    @TableField("status")
    private Integer status;

    @Schema(description = "排序")
    @TableField("sort_order")
    private Integer sortOrder;

    @Schema(description = "备注")
    @TableField("remark")
    private String remark;
}
