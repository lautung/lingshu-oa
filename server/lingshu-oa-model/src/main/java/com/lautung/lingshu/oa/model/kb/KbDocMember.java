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
 * 知识文档级协作者（#393，ADR 0081）：纯关系表，物理删除；只扩权不收窄（READ / EDIT）。
 */
@Data
@Schema(description = "知识文档协作者")
@TableName("kb_doc_member")
public class KbDocMember implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "文档 id")
    @TableField("doc_id")
    private Long docId;

    @Schema(description = "目标类型（USER / DEPT）")
    @TableField("target_type")
    private String targetType;

    @Schema(description = "目标 id（sys_user.id / sys_dept.id）")
    @TableField("target_id")
    private Long targetId;

    @Schema(description = "角色（READ / EDIT）")
    @TableField("role")
    private String role;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;
}
