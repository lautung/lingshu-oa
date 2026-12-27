package com.lautung.lingshu.oa.vo.system;

import com.lautung.lingshu.oa.model.system.SysDictData;
import com.lautung.lingshu.oa.vo.validation.NotBlankIfPresent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 更新字典数据的请求体（#251，ADR 0034）：只要求主键，其余字段为 {@code null} 即不覆盖，
 * 必填列非空时不允许空白串覆盖（#478）。公共字段与长度上限在 {@link SysDictDataRequest}。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "更新字典数据")
public class SysDictDataUpdateRequest extends SysDictDataRequest {

    @NotNull(message = "字典数据标识不能为空")
    @Schema(description = "字典数据id")
    private Long id;

    @Override
    @NotBlankIfPresent(message = "字典类型不能为空")
    public String getDictType() {
        return super.getDictType();
    }

    @Override
    @NotBlankIfPresent(message = "字典标签不能为空")
    public String getDictLabel() {
        return super.getDictLabel();
    }

    @Override
    @NotBlankIfPresent(message = "字典值不能为空")
    public String getDictValue() {
        return super.getDictValue();
    }

    public SysDictData toEntity() {
        SysDictData data = new SysDictData();
        data.setId(id);
        fill(data);
        return data;
    }
}
