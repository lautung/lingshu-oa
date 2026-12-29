package com.lautung.lingshu.oa.vo.process;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.Map;

/**
 * 只读模拟运行请求（#581，ADR 0095）：已保存版本 id 在路径上，目标是授权范围内的申请人，
 * 业务/表单条件字段全部取手填测试数据（不读取真实业务单据）。测试数据只入参不入操作日志
 * （{@link JsonProperty.Access#WRITE_ONLY} 让审计参数序列化省略该字段）。
 */
@Data
@Schema(description = "审批模板模拟运行请求")
public class ProcessTemplateSimulationRequest {

    @NotNull(message = "申请人不能为空")
    @Schema(description = "模拟申请人用户 id（受操作者数据范围限制）")
    private Long applicantId;

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @Schema(description = "按条件字段标识手填的测试数据", hidden = true)
    private Map<String, Object> testData;
}
