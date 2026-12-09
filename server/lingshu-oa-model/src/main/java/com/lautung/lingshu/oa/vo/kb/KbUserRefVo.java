package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 知识库域用户只读展示名视图（#393，不依赖 auth 模块）。
 */
@Data
@Schema(description = "知识库用户展示名")
public class KbUserRefVo {

    @Schema(description = "用户 id")
    private Long id;

    @Schema(description = "展示名（姓名缺失回退用户名）")
    private String displayName;

    @Schema(description = "所属部门 id")
    private Long deptId;
}
