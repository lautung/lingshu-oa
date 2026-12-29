package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 模拟使用的条件字段快照条目（#581）：手填值或按选定申请人从组织数据推导的值。
 */
@Data
@Schema(description = "模拟条件字段值")
public class SimulationFieldVo {

    @Schema(description = "稳定字段标识")
    private String field;

    @Schema(description = "业务名称")
    private String label;

    @Schema(description = "字段类型")
    private String type;

    @Schema(description = "规范化后的取值")
    private Object value;
}
