package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 版本差异报告中的一项业务语义变化（#583，ADR 0093/0095）：分类 + 变化类型 + 可复核文案，
 * 可定位到节点或条件分支。差异由服务端统一计算，发布检查与前端展示共用。
 */
@Data
@Schema(description = "版本差异项")
public class VersionDiffItemVo {

    @Schema(description = "分类：NODE / PARALLEL / CONDITION / APPROVER / APPROVAL_MODE / TIME_LIMIT / SELF_APPROVAL / BACKUP_APPROVER / FORM / SOURCE")
    private String category;

    @Schema(description = "变化类型：ADDED / REMOVED / RENAMED / CHANGED / REORDERED")
    private String changeType;

    @Schema(description = "可读的业务语义变化说明")
    private String message;

    @Schema(description = "定位节点 id（如有）")
    private String nodeId;

    @Schema(description = "定位条件分支或并行路径 id（如有）")
    private String branchId;

    @Schema(description = "变化前取值（如有）")
    private String before;

    @Schema(description = "变化后取值（如有）")
    private String after;
}
