package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 版本对比中的文件差异（#640 T09 / #649，ADR 0110）：图片与附件各自的「新增 / 删除 / 未变」三组。
 *
 * <p>图片项是 {@code kb_image.id}；附件项是 {@link KbDocAttachmentVo}，其 {@code id} 为<b>该版本自有</b>的
 * {@code kb.doc.version} 行 id（供历史附件下载）。「未变」组取目标侧（to）的行。
 *
 * @param <T> 文件项类型
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "版本对比的文件差异分组")
public class KbDocFileDiffVo<T> {

    @Schema(description = "只在目标侧（新增）")
    private List<T> added = new ArrayList<>();

    @Schema(description = "只在来源侧（删除）")
    private List<T> removed = new ArrayList<>();

    @Schema(description = "两版共有（未变）")
    private List<T> unchanged = new ArrayList<>();
}
