package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 发布检查的一条问题（#582，ADR 0095）：按阻断/风险警告/普通提示三级分类，
 * 可定位到对应节点或条件分支；警告带稳定 code 供发布人确认与确认项核对。
 */
@Data
@Schema(description = "发布检查问题")
public class PublishCheckIssueVo {

    @Schema(description = "级别：blocking / warning / info")
    private String level;

    @Schema(description = "稳定标识：警告确认项 code 或问题分类码")
    private String code;

    @Schema(description = "可读原因")
    private String message;

    @Schema(description = "定位节点 id（如有）")
    private String nodeId;

    @Schema(description = "定位条件分支 id（如有）")
    private String branchId;
}
