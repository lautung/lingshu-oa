package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 预约发布审批模板（#604，审批二期 P5b）：预约时间按 UTC+8 业务时间（与服务器
 * {@code LocalDateTime.now()} 同源）；必须核对编辑时读取的修订、填写发布说明，并确认
 * 当前全部风险警告（与立即发布同一校验，到期再次复验）。
 */
@Data
@Schema(description = "预约发布审批模板")
public class ProcessTemplatePublishScheduleRequest {

    @NotNull(message = "预约发布时间不能为空")
    @Schema(description = "预约发布时间（UTC+8 业务时间，须晚于当前时间）")
    private LocalDateTime scheduledAt;

    @NotNull(message = "审批模板修订不能为空")
    @Min(value = 0, message = "审批模板修订无效")
    @Schema(description = "编辑/确认时读取的修订")
    private Integer revision;

    @NotBlank(message = "发布说明不能为空")
    @Size(max = 500, message = "发布说明过长")
    @Schema(description = "本次发布说明（必填，最多 500 字）")
    private String releaseNote;

    @Schema(description = "发布人已确认的风险警告 code 列表（须与当前警告集合一致）")
    private List<String> confirmedWarnings;
}
