package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 文本块级差异的一个操作段（#640 T08 / #648，ADR 0110）：连续的同类型块合并成一段。
 *
 * <p>{@code equal} 两版共有；{@code insert} 只在目标侧（新增，视图标绿）；{@code delete} 只在来源侧
 * （删除，视图标红）。不比较排版细节：块是 HTML 按段落/标题/列表项切出的纯文本。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "文本块级差异操作段")
public class KbDocDiffOpVo {

    @Schema(description = "类型（equal / insert / delete）")
    private String type;

    @Schema(description = "该段包含的文本块（保持原文顺序）")
    private List<String> blocks;
}
