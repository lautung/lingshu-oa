package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 知识库目录树与标题检索节点视图（#393）。
 */
@Data
@Schema(description = "知识库目录树节点")
public class KbDocTreeNodeVo {

    @Schema(description = "节点 id")
    private Long id;

    @Schema(description = "所属空间 id")
    private Long spaceId;

    @Schema(description = "父节点 id")
    private Long parentId;

    @Schema(description = "物化路径")
    private String ancestors;

    @Schema(description = "节点类型（FOLDER / DOC）")
    private String nodeType;

    @Schema(description = "标题")
    private String title;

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

    @Schema(description = "更新时间")
    private Date updateTime;

    @Schema(description = "当前用户是否可编辑/移动")
    private boolean canEdit;

    @Schema(description = "当前用户是否可删除")
    private boolean canDelete;

    @Schema(description = "当前用户是否可管理文档分享")
    private boolean canShare;

    @Schema(description = "子节点列表")
    private List<KbDocTreeNodeVo> children = new ArrayList<>();
}
