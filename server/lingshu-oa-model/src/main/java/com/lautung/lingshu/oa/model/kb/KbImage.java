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
 * 知识库正文内嵌图片（#393/#394，ADR 0081）：物理删除。
 */
@Data
@Schema(description = "知识库正文图片")
@TableName("kb_image")
public class KbImage implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "所属文档 id（NULL 表示尚未保存绑定）")
    @TableField("doc_id")
    private Long docId;

    @Schema(description = "上传人 sys_user.id")
    @TableField("uploader_id")
    private Long uploaderId;

    @Schema(description = "私有桶对象键")
    @TableField("object_key")
    private String objectKey;

    @Schema(description = "MIME 类型")
    @TableField("content_type")
    private String contentType;

    @Schema(description = "文件大小（字节）")
    @TableField("size")
    private Long size;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;
}
