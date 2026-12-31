package com.lautung.lingshu.oa.vo.process;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

/**
 * 保存模拟场景请求（#605）：在已保存的可视化版本上保存场景名称（可空，由服务端命名）、
 * 模拟申请人与手填测试数据。沿用模拟权限与数据范围；测试数据只入参不入操作日志。
 */
@Data
@Schema(description = "审批模板模拟场景保存请求")
public class SimulationScenarioSaveRequest {

    @Size(max = 100, message = "场景名称不能超过100字")
    @Schema(description = "场景名称（可空，留空由服务端按顺序命名）")
    private String name;

    @NotNull(message = "申请人不能为空")
    @Schema(description = "模拟申请人用户 id（受操作者数据范围限制）")
    private Long applicantId;

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @Schema(description = "按条件字段标识手填的测试数据", hidden = true)
    private Map<String, Object> testData;
}
