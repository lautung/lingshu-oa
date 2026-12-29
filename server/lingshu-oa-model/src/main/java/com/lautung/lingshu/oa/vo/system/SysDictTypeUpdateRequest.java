package com.lautung.lingshu.oa.vo.system;

import com.lautung.lingshu.oa.model.system.SysDictType;
import com.lautung.lingshu.oa.vo.validation.NotBlankIfPresent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 更新字典类型的请求体（#251，ADR 0034）：只要求主键，其余字段为 {@code null} 即不覆盖，
 * 必填列非空时不允许空白串覆盖（#478）。公共字段与长度上限在 {@link SysDictTypeRequest}。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "更新字典类型")
public class SysDictTypeUpdateRequest extends SysDictTypeRequest {

    @NotNull(message = "字典类型标识不能为空")
    @Schema(description = "字典类型id")
    private Long id;

    @Override
    @NotBlankIfPresent(message = "字典名称不能为空")
    public String getDictName() {
        return super.getDictName();
    }

    @Override
    @NotBlankIfPresent(message = "字典类型不能为空")
    public String getDictType() {
        return super.getDictType();
    }

    public SysDictType toEntity() {
        SysDictType type = new SysDictType();
        type.setId(id);
        fill(type);
        return type;
    }
}
