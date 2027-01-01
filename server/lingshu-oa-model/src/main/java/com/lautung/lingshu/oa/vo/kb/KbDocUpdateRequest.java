package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 更新知识文档请求（#394）。
 */
@Data
@Schema(description = "更新知识文档")
public class KbDocUpdateRequest {

    @NotNull(message = "文档 id 不能为空")
    @Positive(message = "文档不存在")
    @Schema(description = "文档 id")
    private Long id;

    @NotBlank(message = "文档标题不能为空")
    @Size(max = 100, message = "文档标题不能超过 100 个字符")
    @Schema(description = "文档标题（≤100）")
    private String title;

    @Size(max = 100000, message = "文档正文不能超过 100000 个字符")
    @Schema(description = "正文 HTML（≤100000）")
    private String content;

    @Min(value = 0, message = "文档状态不合法")
    @Max(value = 1, message = "文档状态不合法")
    @Schema(description = "目标状态（可选：0 草稿 / 1 已发布）")
    private Integer status;

    @Schema(description = "同级排序")
    private Integer sortNo;

    @Min(value = 0, message = "编辑基线不合法")
    @Schema(description = "编辑基线（可选，#648 ADR 0110）：读取详情时的 revision；带了就 CAS，"
            + "与他人保存冲突返回 201「文档已被他人修改，请对比后再保存」且不写任何列；不带保持旧行为")
    private Integer baseRevision;
}
