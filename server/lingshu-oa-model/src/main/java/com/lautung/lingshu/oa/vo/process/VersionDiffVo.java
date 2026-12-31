package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 版本差异报告（#583，ADR 0093/0095；#606 支持任意两个可视化版本对比）：比较基线版本与
 * 对比版本的业务语义差异——节点、并行结构、条件、审批人、审批方式、办理时限、自审策略、
 * 备用审批人与表单字段。首次发布没有基线时 firstPublish=true，以新增摘要列出节点与表单字段。
 */
@Data
@Schema(description = "审批模板版本差异报告")
public class VersionDiffVo {

    @Schema(description = "模板 id")
    private Long templateId;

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
