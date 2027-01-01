package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 「本地未保存草稿 vs 当前内容」对比请求（#640 T08 / #648，ADR 0110）：保存冲突后由客户端
 * 带本地标题/正文调用，不写任何数据。
 */
@Data
@Schema(description = "知识文档本地草稿与当前内容对比请求")
public class KbDocVersionCompareRequest {

    @NotBlank(message = "文档标题不能为空")
    @Size(max = 100, message = "文档标题不能超过 100 个字符")
    @Schema(description = "本地未保存的标题（≤100）")
    private String title;

    @Size(max = 100000, message = "文档正文不能超过 100000 个字符")
    @Schema(description = "本地未保存的正文 HTML（≤100000）")
    private String content;
}
