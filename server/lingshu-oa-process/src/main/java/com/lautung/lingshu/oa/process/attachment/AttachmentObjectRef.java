package com.lautung.lingshu.oa.process.attachment;

import com.lautung.lingshu.oa.model.process.Attachment;

/**
 * 已确认业务附件的只读引用（#649，ADR 0110）：{@link AttachmentView} 的字段加对象键。
 *
 * <p>供「跨业务行复用同一对象」的业务键判定同一文件（如知识文档版本附件按 {@code objectKey} 比较）。
 * 对象键是存储细节，只对业务域内部读模型暴露，不进任何 HTTP VO。
 */
public record AttachmentObjectRef(
        Long id,
        String fileName,
        String contentType,
        Long sizeBytes,
        String objectKey) {

    public static AttachmentObjectRef from(Attachment attachment) {
        return new AttachmentObjectRef(
                attachment.getId(),
                attachment.getFileName(),
                attachment.getContentType(),
                attachment.getSizeBytes(),
                attachment.getObjectKey());
    }

    public AttachmentView toView() {
        return new AttachmentView(id, fileName, contentType, sizeBytes, null);
    }
}
