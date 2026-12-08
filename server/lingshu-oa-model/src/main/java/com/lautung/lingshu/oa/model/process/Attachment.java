package com.lautung.lingshu.oa.model.process;

import com.lautung.lingshu.oa.model.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("oa_attachment")
public class Attachment extends BaseEntity {

    public static final String UPLOADING = "UPLOADING";
    public static final String PENDING = "PENDING";
    public static final String ATTACHED = "ATTACHED";
    public static final String DELETED = "DELETED";

    @TableField("process_id")
    private Long processId;

    /**
     * 业务键两列（ADR 0072）：业务归属附件（发票文件、知识库文末附件）指向业务行，
     * 与 {@code process_id} 互斥；提交审批时复制出的快照行只带 {@code process_id}，业务键留空。
     */
    @TableField("business_type")
    private String businessType;

    @TableField("business_id")
    private Long businessId;

    @TableField("owner_user_id")
    private Long ownerUserId;

    @TableField("draft_id")
    private String draftId;

    @TableField("storage_id")
    private String storageId;

    @TableField("object_key")
    private String objectKey;

    @TableField("temporary_object_key")
    private String temporaryObjectKey;

    @TableField("file_name")
    private String fileName;

    @TableField("content_type")
    private String contentType;

    @TableField("size_bytes")
    private Long sizeBytes;

    @TableField("status")
    private String status;

    @TableField("upload_expires_at")
    private Date uploadExpiresAt;
}
