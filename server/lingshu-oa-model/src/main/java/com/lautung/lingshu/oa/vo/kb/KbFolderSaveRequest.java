package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 新建知识目录（#393，ADR 0034）：save 不带主键。
 */
@Data
@Schema(description = "新建知识目录")
public class KbFolderSaveRequest {

    @NotNull(message = "所属空间 id 不能为空")
    @Positive(message = "知识空间不存在")
    @Schema(description = "所属空间 id")
    private Long spaceId;

    @Min(value = 0, message = "目标父目录不存在或不是有效目录")
    @Schema(description = "父目录 id（顶层传 0 或不传）")
    private Long parentId;

    @NotBlank(message = "目录名称不能为空")
    @Size(max = 100, message = "目录名称不能超过 100 个字符")
    @Schema(description = "目录名称（≤100）")
    private String title;

    @Schema(description = "同级排序")
    private Integer sortNo;
}
