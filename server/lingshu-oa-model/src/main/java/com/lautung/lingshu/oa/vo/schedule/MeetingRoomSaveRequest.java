package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalTime;

/**
 * 会议室新增（#389，ADR 0080 §3）：save 不带主键（ADR 0034）。
 *
 * <p>开放时段成对可空；成对时同日内 {@code openEnd > openStart}，由服务层命名 201。
 * 名称在存活记录里唯一也由服务层校验（唯一约束在应用层而不是库）。
 */
@Data
@Schema(description = "新增会议室")
public class MeetingRoomSaveRequest {

    @NotBlank(message = "会议室名称不能为空")
    @Size(max = 60, message = "会议室名称不能超过 60 个字符")
    @Schema(description = "名称（存活记录内唯一）")
    private String name;

    @Size(max = 100, message = "位置不能超过 100 个字符")
    @Schema(description = "位置/楼层")
    private String location;

    @NotNull(message = "容纳人数不能为空")
    @Positive(message = "容纳人数必须为正整数")
    @Schema(description = "容纳人数")
    private Integer capacity;

    @Size(max = 255, message = "设备说明不能超过 255 个字符")
    @Schema(description = "设备说明")
    private String equipment;

    @Schema(description = "开放开始时刻（可空表示全天）")
    private LocalTime openStart;

    @Schema(description = "开放结束时刻（可空表示全天）")
    private LocalTime openEnd;

    @NotNull(message = "是否需要审批不能为空")
    @Min(value = 0, message = "是否需要审批不合法")
    @Max(value = 1, message = "是否需要审批不合法")
    @Schema(description = "是否需审批（0 免审 / 1 需审批）")
    private Integer needApproval;

    @Schema(description = "排序")
    private Integer sortOrder;

    @Size(max = 255, message = "备注不能超过 255 个字符")
    @Schema(description = "备注")
    private String remark;

    @AssertTrue(message = "开放时段必须成对填写或都留空")
    @Schema(hidden = true)
    public boolean isOpenTimePaired() {
        return (openStart == null) == (openEnd == null);
    }

    @AssertTrue(message = "开放结束时刻必须晚于开始时刻")
    @Schema(hidden = true)
    public boolean isOpenTimeOrdered() {
        return openStart == null || openEnd == null || openEnd.isAfter(openStart);
    }
}
