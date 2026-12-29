package com.lautung.lingshu.oa.vo.system;

import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.vo.validation.NotBlankIfPresent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 更新角色的请求体。只要求主键：其余字段为 {@code null} 即不覆盖，非空不允许空白串（#478）；
 * 长度上限对齐 sys_role 列宽（ADR 0036）。公共字段与 fill 在 {@link SysRoleRequest}。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "更新角色")
public class SysRoleUpdateRequest extends SysRoleRequest {

    @NotNull(message = "角色标识不能为空")
    @Schema(description = "角色id")
    private Long id;

    @NotBlankIfPresent(message = "角色名称不能为空")
    @Size(max = 20, message = "角色名称过长")
    @Schema(description = "角色名称")
    private String roleName;

    @NotBlankIfPresent(message = "角色编码不能为空")
    @Size(max = 20, message = "角色编码过长")
    @Schema(description = "角色编码")
    private String roleCode;

    public SysRole toEntity() {
        SysRole role = new SysRole();
        role.setId(id);
        role.setRoleName(roleName);
        role.setRoleCode(roleCode);
        fill(role);
        return role;
    }
}
