package com.lautung.lingshu.oa.vo.process;

import com.lautung.lingshu.oa.model.process.ProcessType;
import com.lautung.lingshu.oa.vo.validation.NotBlankIfPresent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 更新审批类型的请求体。只要求主键：其余字段为 {@code null} 即不覆盖，非空不允许空白串（#478）；
 * 长度上限对齐 oa_process_type 列宽（ADR 0036）。公共字段与 fill 在 {@link ProcessTypeRequest}。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "更新审批类型")
public class ProcessTypeUpdateRequest extends ProcessTypeRequest {

    @NotNull(message = "审批类型标识不能为空")
    @Schema(description = "审批类型id")
    private Long id;

    @NotBlankIfPresent(message = "审批类型名称不能为空")
    @Size(max = 50, message = "审批类型名称过长")
    @Schema(description = "类型名称")
    private String name;

    public ProcessType toEntity() {
        ProcessType processType = new ProcessType();
        processType.setId(id);
        processType.setName(name);
        fill(processType);
        return processType;
    }
}
