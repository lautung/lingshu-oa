package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 重命名或调整目录排序（#393）。
 */
@Data
@Schema(description = "修改知识目录")
public class KbFolderUpdateRequest {

    @NotNull(message = "目录 id 不能为空")
    @Positive(message = "目录不存在")
    @Schema(description = "目录 id")
    private Long id;

    @NotBlank(message = "目录名称不能为空")
    @Size(max = 100, message = "目录名称不能超过 100 个字符")
    @Schema(description = "目录名称（≤100）")
    private String title;

    @Schema(description = "同级排序")
    private Integer sortNo;
}
