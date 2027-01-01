package com.lautung.lingshu.oa.model.kb;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 知识目录与知识文档（#393，ADR 0081）：单表以 node_type 区分 FOLDER / DOC。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "知识目录与文档")
@TableName("kb_doc")
public class KbDoc extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "所属空间 id")
    @TableField("space_id")
    private Long spaceId;

    @Schema(description = "父节点 id（顶层为 0）")
    @TableField("parent_id")
    private Long parentId;

    @Schema(description = "物化路径（包裹逗号，如 ,0, 或 ,0,12,35,）")
    @TableField("ancestors")
    private String ancestors;

    @Schema(description = "节点类型（FOLDER / DOC）")
    @TableField("node_type")
    private String nodeType;

    @Schema(description = "标题（≤100）")
    @TableField("title")
    private String title;

    @Schema(description = "正文 HTML（FOLDER 固定 NULL）")
    @TableField("content")
    private String content;

    @Schema(description = "状态（0 草稿 / 1 已发布；FOLDER 固定 1）")
    @TableField("status")
    private Integer status;

    @Schema(description = "同级排序")
    @TableField("sort_no")
    private Integer sortNo;

    @Schema(description = "创建人 sys_user.id")
    @TableField("created_by")
    private Long createdBy;

    @Schema(description = "最近编辑人 sys_user.id")
    @TableField("updated_by")
    private Long updatedBy;

    @Schema(description = "发布时间")
    @TableField("publish_time")
    private LocalDateTime publishTime;

    @Schema(description = "当前版本号（#648，ADR 0110；草稿恒 0，每次发布生效且内容变化时递增）")
    @TableField("current_version")
    private Integer currentVersion;

    @Schema(description = "编辑基线（#648，ADR 0110；每次写标题/正文递增，作保存 CAS 令牌，与版本号无关）")
    @TableField("revision")
    private Integer revision;
}
