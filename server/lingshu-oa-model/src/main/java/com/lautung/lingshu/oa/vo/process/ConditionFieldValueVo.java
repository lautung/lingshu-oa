package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 一次条件判断实际参与判断的字段及取值（#580，ADR 0094）。
 * 敏感值在读取展示时脱敏：{@code masked} 标记原值已被脱敏或遮蔽。
 */
@Data
@Schema(description = "条件判断参与的字段与值")
public class ConditionFieldValueVo {

    @Schema(description = "稳定字段标识")
    private String field;

    @Schema(description = "字段业务名称（判断时的快照标题）")
    private String label;

    @Schema(description = "字段类型")
    private String type;

    @Schema(description = "参与判断的取值（敏感值已按需脱敏）")
    private Object value;

    @Schema(description = "是否为脱敏后的值")
    private Boolean masked;
}
