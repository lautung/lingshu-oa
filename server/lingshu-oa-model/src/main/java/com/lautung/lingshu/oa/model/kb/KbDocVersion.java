package com.lautung.lingshu.oa.model.kb;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Date;

/**
 * 知识文档发布版本快照（#640 T08 / #648，ADR 0110）：每次发布生效写入一行，只 INSERT 不 UPDATE。
 *
 * <p>不继承 {@code BaseEntity}：快照不可变，没有 {@code update_time}，也不设 {@code is_deleted}
 * ——删除文档后版本行保留但随文档不可见（首期默认永久保留）。{@code image_ids} /
 * {@code attachment_ids} 存升序去重的紧凑 JSON 数组（如 {@code [1,2,3]}），PG 与 H2 都是 text。
 */
@Data
@Schema(description = "知识文档发布版本快照")
@TableName("kb_doc_version")
public class KbDocVersion implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "版本行 id")
    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "所属文档 id")
    @TableField("doc_id")
    private Long docId;

    @Schema(description = "版本号（同一文档内从 1 递增）")
    @TableField("version_no")
    private Integer versionNo;

    @Schema(description = "发布时的标题")
    @TableField("title")
    private String title;

    @Schema(description = "发布时的已消毒正文 HTML")
    @TableField("content")
    private String content;

    @Schema(description = "发布时正文引用的图片 id（JSON 数组）")
    @TableField("image_ids")
    private String imageIds;

    @Schema(description = "发布时文末附件 id（kb.doc 行 id，JSON 数组）")
    @TableField("attachment_ids")
    private String attachmentIds;

    @Schema(description = "内容摘要值（标题 + 正文 + 图片引用 + 附件引用的 SHA-256）")
    @TableField("content_digest")
    private String contentDigest;

    @Schema(description = "编辑人 sys_user.id")
    @TableField("editor_id")
    private Long editorId;

    @Schema(description = "发布时间")
    @TableField("publish_time")
    private LocalDateTime publishTime;

    @Schema(description = "变更说明")
    @TableField("change_note")
    private String changeNote;

    @Schema(description = "写入时间（公共字段 handler 填，ADR 0031）")
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private Date createTime;
}
