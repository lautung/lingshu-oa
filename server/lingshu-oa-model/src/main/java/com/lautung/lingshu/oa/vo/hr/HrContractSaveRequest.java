package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 新增劳动合同（#378，ADR 0071）：只创建、不带主键；员工必须存在且在数据范围内。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "新增劳动合同")
public class HrContractSaveRequest extends HrContractRequest {

    @NotNull(message = "员工档案不能为空")
    @Schema(description = "员工档案 id")
    private Long employeeId;

    @Override
    @NotNull(message = "合同类型不能为空")
    public Integer getContractType() {
        return super.getContractType();
    }

    @Override
    @NotNull(message = "开始日期不能为空")
    public java.time.LocalDate getStartDate() {
        return super.getStartDate();
    }
}
