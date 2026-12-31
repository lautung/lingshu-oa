package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 流程片段插入结果（#609）：目标模板的新设计定义（独立副本、全新标识）与本次插入的顶层节点标识。
 */
@Data
@Schema(description = "审批流程片段插入结果")
public class ProcessFragmentInsertVo {

    @Schema(description = "片段 id")
    private Long fragmentId;

    @Schema(description = "片段名称")
    private String fragmentName;

    @Schema(description = "插入后的目标模板设计定义（JSON）")
    private String designDefinition;

    @Schema(description = "本次插入的顶层新节点标识（按插入顺序）")
    private List<String> insertedNodeIds;
}
