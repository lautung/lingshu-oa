package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改知识空间基本信息（#393）。
 */
@Data
@Schema(description = "修改知识空间")
public class KbSpaceUpdateRequest {

    @NotNull(message = "空间 id 不能为空")
    @Positive(message = "知识空间不存在")
    @Schema(description = "空间 id")
    private Long id;

    @NotBlank(message = "空间名称不能为空")
    @Size(max = 100, message = "空间名称不能超过 100 个字符")
    @Schema(description = "空间名称（≤100）")
    private String name;

    @Size(max = 500, message = "空间简介不能超过 500 个字符")
    @Schema(description = "空间简介（≤500）")
    private String description;

    @NotBlank(message = "可见范围不能为空")
    @Pattern(regexp = "\\s*|ALL_READ|ALL_EDIT|RESTRICTED|PRIVATE", message = "空间可见范围不合法")
    @Schema(description = "可见范围（ALL_READ / ALL_EDIT / RESTRICTED / PRIVATE）")
    private String visibility;

    @Schema(description = "排序")
    private Integer sortNo;
}
