package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;

/**
 * 知识空间视图（#393）。
 */
@Data
@Schema(description = "知识空间视图")
public class KbSpaceVo {

    @Schema(description = "空间 id")
    private Long id;

    @Schema(description = "空间名称")
    private String name;

    @Schema(description = "空间简介")
    private String description;

    @Schema(description = "可见范围")
    private String visibility;

    @Schema(description = "所有者 userId")
    private Long ownerId;

    @Schema(description = "所有者展示名")
    private String ownerName;

    @Schema(description = "状态（1 正常 / 0 已归档）")
    private Integer status;

    @Schema(description = "排序")
    private Integer sortNo;

    @Schema(description = "当前用户在空间内的有效角色（办事面返回，可能为 null 表示仅通过单篇分享进入）")
    private String myRole;

    @Schema(description = "是否为空空间（无任何未软删目录或文档）")
    private boolean empty;

    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "更新时间")
    private Date updateTime;
}
