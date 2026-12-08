package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 新建调岗单（#379，ADR 0071）：只创建、不带主键；单号即单据 id。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "新建调岗单")
public class HrTransferSaveRequest extends HrTransferRequest {

    @Override
    @NotNull(message = "员工档案不能为空")
    public Long getEmployeeId() {
        return super.getEmployeeId();
    }
}
