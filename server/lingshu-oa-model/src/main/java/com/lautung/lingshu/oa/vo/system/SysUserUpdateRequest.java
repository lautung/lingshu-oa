package com.lautung.lingshu.oa.vo.system;

import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.vo.validation.NotBlankIfPresent;
import com.lautung.lingshu.oa.vo.validation.PasswordLength;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 更新用户的请求体。只要求主键：其余字段为 {@code null} 即不覆盖，非空不允许空白串（#478）；
 * 密码为 {@code null} 表示不改密（ADR 0034），非空时同样要求非空白且 6–100 位（#478）；
 * 长度上限对齐 sys_user 列宽（ADR 0036）。公共字段与 fill 在 {@link SysUserRequest}。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "更新用户")
public class SysUserUpdateRequest extends SysUserRequest {

    @NotNull(message = "用户标识不能为空")
    @Schema(description = "用户id")
    private Long id;

    @NotBlankIfPresent(message = "用户名不能为空")
    @Size(max = 20, message = "用户名过长")
    @Schema(description = "用户名")
    private String username;

    @NotBlankIfPresent(message = "密码不能为空")
    @PasswordLength
    @Schema(description = "新密码（明文；为 null 表示不改密）")
    private String password;

    @NotBlankIfPresent(message = "姓名不能为空")
    @Size(max = 20, message = "姓名过长")
    @Schema(description = "姓名")
    private String name;

    public SysUser toEntity() {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setPassword(password);
        user.setName(name);
        fill(user);
        return user;
    }
}
