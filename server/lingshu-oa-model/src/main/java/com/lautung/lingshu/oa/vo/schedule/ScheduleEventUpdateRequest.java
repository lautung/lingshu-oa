package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 日程修改（#390，ADR 0080 §2）：只有组织者能改，改起止时间时受邀人响应整批重置为待确认。
 *
 * <p>关联预约的处置：审批中直接 201 拒绝（单据不反写审批）；未开始的已生效同一事务置
 * {@code -3 已取消} 释放旧时段，改期后按新时间重新占室。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "修改日程")
public class ScheduleEventUpdateRequest extends ScheduleEventSaveRequest {

    @NotNull(message = "日程 id 不能为空")
    @Positive(message = "日程不存在")
    @Schema(description = "日程 id")
    private Long id;
}
