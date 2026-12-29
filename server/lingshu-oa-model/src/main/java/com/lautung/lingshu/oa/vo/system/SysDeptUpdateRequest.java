package com.lautung.lingshu.oa.vo.system;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.vo.validation.NotBlankIfPresent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.Setter;

/**
 * 更新部门的请求体。只要求主键：其余字段为 {@code null} 即不覆盖，非空不允许空白串（#478）。
 * 显式送 {@code parentId}（含 0）才移动；父级不存在、指向自己或自己的下级由 service 拒绝，
 * 移动后整棵子树的 ancestors 一并重算（#247）。
 * 仅当请求体显式包含 {@code leaderUserId}（含 {@code null}）时才更新/清空负责人，省略时保留旧值（#479）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "更新部门")
public class SysDeptUpdateRequest extends SysDeptRequest {

    @NotNull(message = "部门标识不能为空")
    @Schema(description = "部门id")
    private Long id;

    @Schema(description = "上级部门id，0 表示顶层")
    private Long parentId;

    @NotBlankIfPresent(message = "部门名称不能为空")
    @Size(max = 50, message = "部门名称过长")
    @Schema(description = "部门名称")
    private String name;

    @JsonIgnore
    @Schema(hidden = true)
    @Setter(AccessLevel.NONE)
    private boolean leaderUserIdSpecified;

    @Override
    public void setLeaderUserId(Long leaderUserId) {
        super.setLeaderUserId(leaderUserId);
        this.leaderUserIdSpecified = true;
    }

    public SysDept toEntity() {
        SysDept dept = new SysDept();
        dept.setId(id);
        dept.setParentId(parentId);
        dept.setName(name);
        fill(dept);
        return dept;
    }
}
