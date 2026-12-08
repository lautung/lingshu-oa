package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;

/**
 * 业务附件视图（#384，ADR 0072）：{@code oa_attachment} 业务键行在详情里的投影。
 *
 * <p>放在 model 而不是直接复用 process 的 {@code AttachmentView}：model 模块不依赖 process
 * （ArchUnit 分层），VO 由 expense 服务在装配详情时映射。
 */
@Data
@Schema(description = "业务附件")
public class ExpenseAttachmentVo {

    @Schema(description = "附件 id")
    private Long id;

    @Schema(description = "文件名")
    private String fileName;

    @Schema(description = "内容类型")
    private String contentType;

    @Schema(description = "大小（字节）")
    private Long sizeBytes;

    @Schema(description = "上传时间")
    private Date createTime;
}
