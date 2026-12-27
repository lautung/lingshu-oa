package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 新增知识空间（#393，ADR 0034）：save 不带主键，创建时至少指定一名空间 ADMIN。
 */
@Data
@Schema(description = "新增知识空间")
public class KbSpaceSaveRequest {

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

    @NotEmpty(message = "请至少指定一名空间管理员")
    @Size(max = 100, message = "空间管理员不能超过 100 人")
    @Schema(description = "初始空间管理员用户 id 列表")
    private List<@NotNull(message = "管理员用户标识不能为空")
            @Positive(message = "管理员用户标识不合法") Long> adminUserIds;
}
