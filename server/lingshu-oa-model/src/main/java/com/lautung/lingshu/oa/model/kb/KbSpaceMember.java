package com.lautung.lingshu.oa.model.kb;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 知识空间协作者（#393，ADR 0081）：纯关系表，物理删除。
 */
@Data
@Schema(description = "知识空间协作者")
@TableName("kb_space_member")
public class KbSpaceMember implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "空间 id")
    @TableField("space_id")
    private Long spaceId;

    @Schema(description = "目标类型（USER / DEPT）")
    @TableField("target_type")
    private String targetType;

    @Schema(description = "目标 id（sys_user.id / sys_dept.id）")
    @TableField("target_id")
    private Long targetId;

    @Schema(description = "角色（READ / EDIT / ADMIN）")
    @TableField("role")
    private String role;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;
}
