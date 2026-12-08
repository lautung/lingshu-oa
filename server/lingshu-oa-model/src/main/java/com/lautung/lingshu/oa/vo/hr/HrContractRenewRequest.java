package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 续签劳动合同（#378，ADR 0071）：不带主键，员工取被续签合同的那一位；
 * 同事务把旧合同置「已续签」并插入本合同（生效）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "续签劳动合同")
public class HrContractRenewRequest extends HrContractRequest {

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
