package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;

/**
 * 劳动合同写入的公共核心（#378，ADR 0071）：新增与续签共享字段，均不带主键。
 *
 * <p>类型/开始日期为空由壳上 Bean Validation 拒绝；「结束日期必填（无固定期限除外）」
 * 与「结束日期不早于开始日期」是跨字段规则，在 service 里做命名 201。
 */
@Data
public abstract class HrContractRequest {

    @Schema(description = "合同类型（1 固定期限 / 2 无固定期限 / 3 实习 / 4 劳务）")
    private Integer contractType;

    @Schema(description = "开始日期")
    private LocalDate startDate;

    @Schema(description = "结束日期（无固定期限为空）")
    private LocalDate endDate;

    @Schema(description = "签订日期")
    private LocalDate signedDate;

    @Size(max = 255, message = "备注过长")
    @Schema(description = "备注")
    private String remark;
}
