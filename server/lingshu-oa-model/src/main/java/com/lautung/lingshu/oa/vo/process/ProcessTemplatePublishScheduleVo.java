package com.lautung.lingshu.oa.vo.process;

import com.lautung.lingshu.oa.model.process.ProcessTemplatePublishSchedule;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Date;

/** 审批模板预约发布投影（#604）：模板列表/详情、编辑页与预约查询共用。 */
@Data
@Schema(description = "审批模板预约发布")
public class ProcessTemplatePublishScheduleVo {

    @Schema(description = "预约记录 id")
    private Long id;

    @Schema(description = "所属模板层 id")
    private Long templateId;

    @Schema(description = "被预约的模板版本 id")
    private Long versionId;

    @Schema(description = "预约发布时间（UTC+8 业务时间）")
    private LocalDateTime scheduledAt;

    @Schema(description = "状态：PENDING / EXECUTED / FAILED / CANCELLED")
    private String status;

    @Schema(description = "预约人用户 id")
    private Long operatorId;

    @Schema(description = "预约时填写的发布说明")
    private String releaseNote;

    @Schema(description = "到期执行时间")
    private LocalDateTime executedAt;

    @Schema(description = "到期复验/切换失败原因")
    private String failureReason;

    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "更新时间")
    private Date updateTime;

    public static ProcessTemplatePublishScheduleVo of(ProcessTemplatePublishSchedule row) {
        if (row == null) {
            return null;
        }
        ProcessTemplatePublishScheduleVo vo = new ProcessTemplatePublishScheduleVo();
        vo.setId(row.getId());
        vo.setTemplateId(row.getTemplateId());
        vo.setVersionId(row.getProcessTemplateId());
        vo.setScheduledAt(row.getScheduledAt());
        vo.setStatus(row.getStatus());
        vo.setOperatorId(row.getOperatorId());
        vo.setReleaseNote(row.getReleaseNote());
        vo.setExecutedAt(row.getExecutedAt());
        vo.setFailureReason(row.getFailureReason());
        vo.setCreateTime(row.getCreateTime());
        vo.setUpdateTime(row.getUpdateTime());
        return vo;
    }
}
