package com.lautung.lingshu.oa.model.kb;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 知识空间（#393，ADR 0081）：知识库顶层容器。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "知识空间")
@TableName("kb_space")
public class KbSpace extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "空间名称（≤100）")
    @TableField("name")
    private String name;

    @Schema(description = "空间简介（≤500，可空）")
    @TableField("description")
    private String description;

    @Schema(description = "可见范围（ALL_READ / ALL_EDIT / RESTRICTED / PRIVATE）")
    @TableField("visibility")
    private String visibility;

    @Schema(description = "创建人/所有者 sys_user.id")
    @TableField("owner_id")
    private Long ownerId;

    @Schema(description = "状态（1 正常 / 0 已归档）")
    @TableField("status")
    private Integer status;

    @Schema(description = "排序")
    @TableField("sort_no")
    private Integer sortNo;
}
