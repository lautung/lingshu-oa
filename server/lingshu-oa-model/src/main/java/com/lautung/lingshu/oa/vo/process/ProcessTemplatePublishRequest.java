package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 发布审批模板的请求体（#574/#582/#583，ADR 0093/0095）：发布必须核对发布人确认时读取的修订，
 * 过期修订被拒绝且不切换版本；必须填写发布说明；可视化版本还必须携带对当前全部风险警告的
 * 确认项（{@code confirmedWarnings} 为发布检查返回的警告 code 列表，须与当前警告集合一致）。
 */
@Data
@Schema(description = "发布审批模板")
public class ProcessTemplatePublishRequest {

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
