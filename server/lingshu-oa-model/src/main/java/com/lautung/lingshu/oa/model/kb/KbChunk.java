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
 * 知识文档发布快照的检索分块（#640 T11 / #651，ADR 0112）：按章节段落切分，存纯文本、
 * 分词后的 title_text/body_text 与 Token 数；(doc_id, version_no, chunk_no) 唯一。
 *
 * <p>不映射 PostgreSQL 生成列 {@code tsv}（H2 降级表没有该列）；写入只 INSERT，重建时按
 * (doc_id, version_no) 整版替换。T13 将在此表或伴生表上加向量列。
 */
@Data
@Schema(description = "知识文档检索分块")
@TableName("kb_chunk")
public class KbChunk implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "分块行 id")
    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "所属文档 id")
    @TableField("doc_id")
    private Long docId;

    @Schema(description = "来源版本号")
    @TableField("version_no")
    private Integer versionNo;

    @Schema(description = "版本内分块序号（从 1 起）")
    @TableField("chunk_no")
    private Integer chunkNo;

    @Schema(description = "标题分词后的检索文本")
    @TableField("title_text")
    private String titleText;

    @Schema(description = "分块纯文本分词后的检索文本")
    @TableField("body_text")
    private String bodyText;

    @Schema(description = "分块纯文本（不含 HTML 标签）")
    @TableField("content")
    private String content;

    @Schema(description = "分块 Token 数（CJK 单字 + ASCII 词）")
    @TableField("token_count")
    private Integer tokenCount;

    @Schema(description = "写入时间（公共字段 handler 填，ADR 0031）")
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private Date createTime;
}
