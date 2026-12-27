package com.lautung.lingshu.oa.vo.system;

import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.vo.validation.NotBlankIfPresent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * SysPost 写请求的公共核心（ADR 0047）：Save/Update 两半注解一致的字段与落库填充。
 * postCode/name 的必填性是 ADR 0034 seam 的两半语义（save 必填 / update 缺省不覆盖、非空禁空白 #478），
 * save 壳在自己的 getter 上声明 {@code @NotBlank}；长度上限与非空禁空白只在这里写一次。
 */
@Data
public abstract class SysPostRequest {

    @NotBlankIfPresent(message = "岗位编码不能为空")
    @Size(max = 50, message = "岗位编码过长")
    @Schema(description = "岗位编码")
    private String postCode;

    @NotBlankIfPresent(message = "岗位名称不能为空")
    @Size(max = 50, message = "岗位名称过长")
    @Schema(description = "岗位名称")
    private String name;

    @Schema(description = "排序")
    private Integer sortValue;

    @Min(value = 0, message = "状态只能为 0 或 1")
    @Max(value = 1, message = "状态只能为 0 或 1")
    @Schema(description = "状态（1：正常 0：停用）")
    private Integer status;

    /** 填充公共字段；壳的 toEntity 设完自己的字段后调用。 */
    protected void fill(SysPost post) {
        post.setPostCode(postCode);
        post.setName(name);
        post.setSortValue(sortValue);
        post.setStatus(status);
    }
}
