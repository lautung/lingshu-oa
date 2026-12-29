package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 版本差异报告（#583，ADR 0093/0095）：比较当前生效版本（发布前基线）与待发布版本的
 * 业务语义差异。首次发布没有基线时 firstPublish=true，以新增摘要列出节点与表单字段。
 */
@Data
@Schema(description = "审批模板版本差异报告")
public class VersionDiffVo {

    @Schema(description = "基线版本 id（当前生效版本；首次发布为空）")
    private Long baselineVersionId;

    @Schema(description = "基线版本号")
    private Integer baselineVersionNo;

    @Schema(description = "待发布版本 id")
    private Long candidateVersionId;

    @Schema(description = "待发布版本号")
    private Integer candidateVersionNo;

    @Schema(description = "是否首次发布（无基线版本）")
    private boolean firstPublish;

    @Schema(description = "是否存在业务语义变化")
    private boolean hasChanges;

    @Schema(description = "差异摘要（首次发布为新增摘要，否则按分类计数）")
    private String summary;

    @Schema(description = "逐项业务语义变化")
    private List<VersionDiffItemVo> items = new ArrayList<>();
}
