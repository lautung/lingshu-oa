package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 「我的日程」区间筛选（#390）：按自然日给出区间，服务端转成半开区间
 * {@code [当天 00:00, 止日次日 00:00)}。
 */
@Data
@Schema(description = "我的日程查询")
public class ScheduleEventQueryVo {

    @Schema(description = "起始日期（缺省今天）")
    private LocalDate beginDate;

    @Schema(description = "截止日期（缺省起始日期 + 30 天）")
    private LocalDate endDate;
}
