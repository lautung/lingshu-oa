package com.lautung.lingshu.oa.vo.system;

import com.lautung.lingshu.oa.model.system.SysMenu;
import com.lautung.lingshu.oa.vo.validation.NotBlankIfPresent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Objects;

/**
 * 更新菜单的请求体。只要求主键：其余字段为 {@code null} 即不覆盖，非空不允许空白串覆盖必填列（#478）；
 * 类型收 0/1/2；显式送 2 时要求权限标识、path/component 必须为空（按钮更新允许送 {@code ""}）；
 * 类型为菜单时不允许把组件路径清空，未发送（null，保留旧行）的判定在 updateMenu 的 service 里——
 * 边界看不到旧行，不补默认值也不猜测（ADR 0036）。公共字段与 fill 在 {@link SysMenuRequest}。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "更新菜单")
public class SysMenuUpdateRequest extends SysMenuRequest {

    @NotNull(message = "菜单标识不能为空")
    @Schema(description = "菜单id")
    private Long id;

    @Schema(description = "所属上级，0 表示顶层")
    private Long parentId;

    @NotBlankIfPresent(message = "菜单名称不能为空")
    @Size(max = 50, message = "菜单名称过长")
    @Schema(description = "名称")
    private String name;

    @Min(value = 0, message = "菜单类型只能为 0、1 或 2")
    @Max(value = 2, message = "菜单类型只能为 0、1 或 2")
    @Schema(description = "类型(0:目录,1:菜单,2:按钮)")
    private Integer type;

    @Size(max = 200, message = "路由地址过长")
    @Schema(description = "路由地址")
    private String path;

    /**
     * 显式传入目录/页面类型时禁止空白路由；未传 {@code type} 的局部更新只拦截纯空白串（{@code "   "}），
     * 允许 {@code ""} 放行至 {@code updateMenu} 合并旧行后按实际类型裁决（避免误拦省略 {@code type} 的按钮局部更新）。
     */
    @AssertTrue(message = "路由地址不能为空")
    @Schema(hidden = true)
    public boolean isPathNotBlankIfPresent() {
        if (Objects.equals(type, 2) || path == null) {
            return true;
        }
        if (type == null && path.isEmpty()) {
            return true;
        }
        return !path.isBlank();
    }

    @AssertTrue(message = "按钮的路由地址必须为空")
    @Schema(hidden = true)
    public boolean isButtonPathEmpty() {
        return !Objects.equals(type, 2) || !hasText(path);
    }

    @AssertTrue(message = "按钮的组件路径必须为空")
    @Schema(hidden = true)
    public boolean isButtonComponentEmpty() {
        return !Objects.equals(type, 2) || !hasText(getComponent());
    }

    @AssertTrue(message = "按钮权限标识不能为空")
    @Schema(hidden = true)
    public boolean isButtonPermsFilled() {
        return !Objects.equals(type, 2) || hasText(getPerms());
    }

    /** 显式送来的组件路径不能是空白：空白会按 MyBatis-Plus 的非空策略覆盖旧行。 */
    @AssertTrue(message = "类型为菜单时组件路径不能为空")
    @Schema(hidden = true)
    public boolean isPageComponentFilled() {
        return !Objects.equals(type, 1) || getComponent() == null || !getComponent().isBlank();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public SysMenu toEntity() {
        SysMenu menu = new SysMenu();
        menu.setId(id);
        menu.setParentId(parentId);
        menu.setName(name);
        menu.setType(type);
        menu.setPath(path);
        fill(menu);
        return menu;
    }
}
