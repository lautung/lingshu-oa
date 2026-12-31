package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 模拟场景前后路径差异（#605）：与最近一次结果的节点路径、分支命中、运营审批人与结果比较。
 */
@Data
@Schema(description = "模拟场景路径差异")
public class SimulationScenarioDiffVo {

    @Schema(description = "是否有可比较的历史结果")
    private boolean hasBaseline;

    @Schema(description = "路径是否发生变化")
    private boolean changed;

    @Schema(description = "差异摘要（路径无变化 / 路径发生变化）")
    private String summary;

    @Schema(description = "逐项变化列表")
    private List<SimulationScenarioChangeVo> changes;
}
