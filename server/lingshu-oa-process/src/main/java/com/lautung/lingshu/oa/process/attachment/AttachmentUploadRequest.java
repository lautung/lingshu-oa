package com.lautung.lingshu.oa.process.attachment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class AttachmentUploadRequest {

    private Long processId;
    private String draftId;

    /**
     * 业务键（#383，ADR 0072）：与 {@code processId}/{@code draftId} 互斥；上传/移除权限由
     * {@link BusinessAttachmentAccessPort} 回答。业务附件确认后直接 {@code ATTACHED}，不进
     * pending 的 24 小时清理。
     */
    @Size(max = 64, message = "业务类型过长")
    private String businessType;

    private Long businessId;

    @NotBlank(message = "附件文件名不能为空")
    @Size(max = 512, message = "附件文件名过长")
    private String fileName;

    private String contentType;

    @NotNull(message = "附件大小不能为空")
    @Positive(message = "附件大小必须大于 0")
    private Long sizeBytes;
}
