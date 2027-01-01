package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 手动重建检索索引进度（#640 T11 / #651，ADR 0112）：按 Outbox 状态计数。
 */
@Data
@Schema(description = "知识库索引重建状态")
public class KbReindexStatusVo {

    @Schema(description = "待处理任务数")
    private long pending;

    @Schema(description = "处理中任务数")
    private long processing;

    @Schema(description = "已完成任务数")
    private long done;

    @Schema(description = "失败任务数")
    private long failed;

    @Schema(description = "任务总数")
    private long total;
}
