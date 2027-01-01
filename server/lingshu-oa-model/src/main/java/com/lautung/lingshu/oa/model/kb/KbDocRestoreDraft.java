package com.lautung.lingshu.oa.model.kb;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("kb_doc_restore_draft")
public class KbDocRestoreDraft {
    @TableId(type = IdType.INPUT)
    private Long docId;
    private String draftId;
    private Integer baseRevision;
    private String baseAttachmentIds;
    private Integer sourceVersionNo;
    private String title;
    private String content;
    private String imageIds;
    private String attachmentIds;
    private Long createdBy;
}
