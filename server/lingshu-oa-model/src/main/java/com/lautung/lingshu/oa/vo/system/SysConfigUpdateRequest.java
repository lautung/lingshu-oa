package com.lautung.lingshu.oa.vo.system;

import com.lautung.lingshu.oa.model.system.SysConfig;
import com.lautung.lingshu.oa.vo.validation.NotBlankIfPresent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 更新参数的请求体（#252，ADR 0034）：只要求主键，其余字段为 {@code null} 即不覆盖，
 * 必填列非空时不允许空白串覆盖（#478）。builtin 不来自请求；内置项的保护由 service 按库里的行判定。
 * 公共字段与长度上限在 {@link SysConfigRequest}。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "更新参数")
public class SysConfigUpdateRequest extends SysConfigRequest {

    @NotNull(message = "参数标识不能为空")
    @Schema(description = "参数id")
    private Long id;

    @Override
    @NotBlankIfPresent(message = "参数键不能为空")
    public String getConfigKey() {
        return super.getConfigKey();
    }

    @Override
    @NotBlankIfPresent(message = "参数名称不能为空")
    public String getConfigName() {
        return super.getConfigName();
    }

    public SysConfig toEntity() {
        SysConfig config = new SysConfig();
        config.setId(id);
        fill(config);
        return config;
    }
}
