package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 知识文档版本对比结果（#640 T08 / #648，ADR 0110）：标题差异 + 正文文本块级结构化 ops。
 * 任意两版对比与「本地未保存草稿 vs 当前内容」冲突对比共用同一形状。
 */
@Data
@Schema(description = "知识文档版本对比结果")
public class KbDocVersionDiffVo {

    @Schema(description = "来源版本号（冲突对比时为文档当前版本号 currentVersion）")
    private Integer fromVersionNo;

    @Schema(description = "目标版本号（冲突对比时为文档当前版本号 currentVersion）")
    private Integer toVersionNo;

    @Schema(description = "标题是否变化")
    private boolean titleChanged;

    @Schema(description = "来源标题")
    private String fromTitle;

    @Schema(description = "目标标题")
    private String toTitle;

    @Schema(description = "正文文本块级差异操作段")
    private List<KbDocDiffOpVo> ops = new ArrayList<>();

    @Schema(description = "图片差异（#649）：按 kb_image.id 比较，新增 / 删除 / 未变三组；仅任意两版对比返回")
    private KbDocFileDiffVo<Long> imageDiff;

    @Schema(description = "附件差异（#649）：按 object_key 判定同一文件，新增 / 删除 / 未变三组；"
            + "项的 id 是该版本自有的 kb.doc.version 行 id，供历史附件下载；仅任意两版对比返回")
    private KbDocFileDiffVo<KbDocAttachmentVo> attachmentDiff;

    @Schema(description = "文档当前版本号（仅「本地草稿 vs 当前内容」冲突对比返回；两版对比为 null）")
    private Integer currentVersionNo;

    @Schema(description = "文档当前编辑基线（仅冲突对比返回）：再次保存必须改用它作 baseRevision，"
            + "否则仍是过期基线")
    private Integer revision;
}
