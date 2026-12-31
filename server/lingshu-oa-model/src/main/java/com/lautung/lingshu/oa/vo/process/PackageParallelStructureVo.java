package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 流程包中的并行结构（#610）：并行网关（fork/join）或多实例活动。 */
@Data
@Schema(description = "流程包并行结构")
public class PackageParallelStructureVo {

    @Schema(description = "结构 id（网关 id 或活动 id）")
    private String structureId;

    @Schema(description = "结构名称")
    private String name;

    @Schema(description = "结构种类：PARALLEL_GATEWAY / MULTI_INSTANCE")
    private String kind;

    @Schema(description = "BPMN 节点类型")
    private String elementType;

    @Schema(description = "并行网关角色：FORK / JOIN / GATEWAY；多实例为 MULTI_INSTANCE")
    private String role;

    @Schema(description = "并行网关出向分支目标")
    private List<PackageNodeRefVo> branchTargets = new ArrayList<>();

    @Schema(description = "多实例是否顺序执行")
    private boolean sequential;

    @Schema(description = "多实例集合表达式")
    private String collection;

    @Schema(description = "多实例循环基数")
    private String loopCardinality;

    @Schema(description = "多实例完成条件")
    private String completionCondition;

    @Schema(description = "可视化设计器是否可直接表达该结构")
    private boolean designerExpressible;

    @Schema(description = "不可直接表达时的原因")
    private String reason;
}
