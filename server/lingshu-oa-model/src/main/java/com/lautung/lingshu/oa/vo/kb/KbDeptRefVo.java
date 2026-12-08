package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 知识库域部门只读视图（#393，不依赖 auth 模块）。
 */
@Data
@Schema(description = "知识库部门选项")
public class KbDeptRefVo {

    @Schema(description = "部门 id")
    private Long id;

    @Schema(description = "部门名称")
    private String name;

    @Schema(description = "上级部门 id")
    private Long parentId;
}
