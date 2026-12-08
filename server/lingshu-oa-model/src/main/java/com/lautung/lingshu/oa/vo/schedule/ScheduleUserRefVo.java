package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 日程域的「用户展示名」小读视图（#388，ADR 0080 §6）：组织者/受邀人/预约人姓名，
 * 由 schedule 自己的只读 Mapper 查（不依赖 auth 模块），显式只读存活账号。
 */
@Data
@Schema(description = "日程域用户展示名")
public class ScheduleUserRefVo {

    @Schema(description = "用户 id")
    private Long id;

    @Schema(description = "展示名（姓名，缺失回退用户名）")
    private String displayName;

    @Schema(description = "当前部门 id")
    private Long deptId;
}
