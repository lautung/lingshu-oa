package com.lautung.lingshu.oa.model.kb;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Date;

/**
 * 知识库索引同步 Outbox（#640 T11 / #651，ADR 0112）：与文档/版本快照写在同一事务入队，
 * 只存 doc/version/chunk 标识与目标摘要值，不存内容与可读用户集。
 */
@Data
@Schema(description = "知识库索引同步任务")
@TableName("kb_index_outbox")
public class KbIndexOutbox implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final String EVENT_INDEX = "INDEX";
    public static final String EVENT_DELETE = "DELETE";
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_PROCESSING = "PROCESSING";
    public static final String STATUS_DONE = "DONE";
    public static final String STATUS_FAILED = "FAILED";

    @Schema(description = "任务行 id")
    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "文档 id")
    @TableField("doc_id")
    private Long docId;

    @Schema(description = "目标版本号（0 表示整文档/所有版本重建）")
    @TableField("version_no")
    private Integer versionNo;

    @Schema(description = "目标分块号（0 表示整版本，T13 复用）")
    @TableField("chunk_no")
    private Integer chunkNo;

    @Schema(description = "目标任务的目标内容摘要值")
    @TableField("digest")
    private String digest;

    @Schema(description = "事件类型（INDEX / DELETE）")
    @TableField("event_type")
    private String eventType;

    @Schema(description = "状态（PENDING / PROCESSING / DONE / FAILED）")
    @TableField("status")
    private String status;

    @Schema(description = "已尝试次数")
    @TableField("attempts")
    private Integer attempts;

    @Schema(description = "下次可认领时间")
    @TableField("next_attempt_time")
    private LocalDateTime nextAttemptTime;

    @Schema(description = "认领时间")
    @TableField("locked_at")
    private LocalDateTime lockedAt;

    @Schema(description = "最后一次失败原因（截断）")
    @TableField("last_error")
    private String lastError;

    @Schema(description = "写入时间（公共字段 handler 填）")
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private Date createTime;

    @Schema(description = "更新时间（公共字段 handler 填）")
    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;
}
