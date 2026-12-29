package com.lautung.lingshu.oa.vo.process;

import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.vo.validation.NotBlankIfPresent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 更新审批模板的请求体。只要求主键：其余字段为 {@code null} 即不覆盖，非空不允许空白串（#478）；
 * 长度上限对齐 oa_process_template 列宽（ADR 0036）。公共字段与 fill 在 {@link ProcessTemplateRequest}。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "更新审批模板")
public class ProcessTemplateUpdateRequest extends ProcessTemplateRequest {

    @NotNull(message = "审批模板标识不能为空")
    @Schema(description = "审批模板id")
    private Long id;

    @NotNull(message = "审批模板修订不能为空")
    @Min(value = 0, message = "审批模板修订无效")
    @Schema(description = "编辑时读取的修订（乐观锁）")
    private Integer revision;

    @NotBlankIfPresent(message = "审批模板名称不能为空")
    @Size(max = 50, message = "审批模板名称过长")
    @Schema(description = "模板名称")
    private String name;

    @Schema(description = "审批类型id")
    private Long processTypeId;

    public ProcessTemplate toEntity() {
        ProcessTemplate template = new ProcessTemplate();
        template.setId(id);
        template.setRevision(revision);
        template.setName(name);
        template.setProcessTypeId(processTypeId);
        fill(template);
        return template;
    }
}
