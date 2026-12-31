package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 模拟场景批量重跑结果（#605）：按模板/版本批量重跑已保存场景并比较修改前后路径变化。
 */
@Data
@Schema(description = "模拟场景批量重跑结果")
public class SimulationScenarioRerunVo {

    @Schema(description = "被重跑的模板版本 id")
    private Long templateVersionId;

    @Schema(description = "当前已保存内容指纹")
    private String contentFingerprint;

    @Schema(description = "场景总数")
    private int total;

    @Schema(description = "路径发生变化的场景数")
    private int changed;

    @Schema(description = "本次运行失败或无法执行的场景数")
    private int failed;

    @Schema(description = "逐场景重跑结果")
    private List<SimulationScenarioRerunItemVo> items;
}
