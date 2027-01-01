package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 知识文档详情视图（#394，ADR 0081）。
 */
@Data
@Schema(description = "知识文档详情")
public class KbDocDetailVo {

    @Schema(description = "文档 id")
    private Long id;

    @Schema(description = "所属空间 id")
    private Long spaceId;

    @Schema(description = "父目录 id")
    private Long parentId;

    @Schema(description = "物化路径")
    private String ancestors;

    @Schema(description = "节点类型（DOC）")
    private String nodeType;

    @Schema(description = "标题")
    private String title;

    @Schema(description = "已消毒的正文 HTML")
    private String content;

    @Schema(description = "状态（0 草稿 / 1 已发布）")
    private Integer status;

    @Schema(description = "同级排序")
    private Integer sortNo;

    @Schema(description = "创建人 id")
    private Long createdBy;

    @Schema(description = "创建人展示名")
    private String createdByName;

    @Schema(description = "最近编辑人 id")
    private Long updatedBy;

    @Schema(description = "最近编辑人展示名")
    private String updatedByName;

    @Schema(description = "发布时间")
    private LocalDateTime publishTime;

    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "最近更新时间")
    private Date updateTime;

    @Schema(description = "当前用户有效权限（READ / EDIT / ADMIN）")
    private String myRole;

    @Schema(description = "当前用户是否可编辑")
    private boolean canEdit;

    @Schema(description = "当前用户是否可删除")
    private boolean canDelete;

    @Schema(description = "当前用户是否可分享（管理文档协作者）")
    private boolean canShare;

    @Schema(description = "当前用户是否可撤回为草稿")
    private boolean canWithdraw;

    @Schema(description = "当前版本号（#648 ADR 0110；草稿恒 0）")
    private Integer currentVersion;

    @Schema(description = "编辑基线（#648 ADR 0110）：再次保存时作为 baseRevision 带回做 CAS")
    private Integer revision;

    @Schema(description = "文末独立附件列表")
    private List<KbDocAttachmentVo> attachments = new ArrayList<>();
}
