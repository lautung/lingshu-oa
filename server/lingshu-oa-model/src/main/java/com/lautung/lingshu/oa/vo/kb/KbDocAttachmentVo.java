package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 知识文档文末业务附件视图（#394，复用 {@code oa_attachment(kb.doc)}）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "知识文档文末附件")
public class KbDocAttachmentVo {

    @Schema(description = "附件 id")
    private Long id;

    @Schema(description = "文件名")
    private String fileName;

    @Schema(description = "MIME 类型")
    private String contentType;

    @Schema(description = "文件大小（字节）")
    private Long sizeBytes;
}
