package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 空间/文档协作者新增或更新请求（#393）。
 */
@Data
@Schema(description = "协作者保存请求")
public class KbMemberRequest {

    @NotBlank(message = "目标类型不能为空")
    @Schema(description = "目标类型（USER / DEPT）")
    private String targetType;

    @NotNull(message = "目标 id 不能为空")
    @Schema(description = "目标 id（sys_user.id / sys_dept.id）")
    private Long targetId;

    @NotBlank(message = "协作者角色不能为空")
    @Schema(description = "角色（空间支持 READ/EDIT/ADMIN；文档支持 READ/EDIT）")
    private String role;
}
