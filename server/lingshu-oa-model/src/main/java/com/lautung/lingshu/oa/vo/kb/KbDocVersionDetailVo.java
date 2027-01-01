package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 知识文档版本详情（#640 T08 / #648，ADR 0110）：标题/正文/图片 id/版本自有附件行。
 */
@Data
@Schema(description = "知识文档版本详情")
public class KbDocVersionDetailVo {

    @Schema(description = "版本行 id")
    private Long id;

    @Schema(description = "版本号")
    private Integer versionNo;

    @Schema(description = "文档 id")
    private Long docId;

    @Schema(description = "该版本的标题")
    private String title;

    @Schema(description = "该版本的已消毒正文 HTML")
    private String content;

    @Schema(description = "该版本正文引用的图片 id")
    private List<Long> imageIds = new ArrayList<>();

    @Schema(description = "该版本自有的附件行（下载走 kb.doc.version/{版本 id}/{附件 id}）")
    private List<KbDocAttachmentVo> attachments = new ArrayList<>();

    @Schema(description = "编辑人 id")
    private Long editorId;

    @Schema(description = "编辑人展示名")
    private String editorName;

    @Schema(description = "发布（生效）时间")
    private LocalDateTime publishTime;

    @Schema(description = "变更说明")
    private String changeNote;

    @Schema(description = "内容摘要值")
    private String contentDigest;
}
