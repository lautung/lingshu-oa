package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;

/**
 * 空间/文档协作者视图（#393）。
 */
@Data
@Schema(description = "协作者视图")
public class KbMemberVo {

    @Schema(description = "关系记录 id")
    private Long id;

    @Schema(description = "目标类型（USER / DEPT）")
    private String targetType;

    @Schema(description = "目标 id")
    private Long targetId;

    @Schema(description = "目标展示名（用户名或部门名）")
    private String targetName;

    @Schema(description = "角色")
    private String role;

    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "更新时间")
    private Date updateTime;
}
