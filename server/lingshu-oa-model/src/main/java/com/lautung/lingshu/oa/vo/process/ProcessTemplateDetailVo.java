package com.lautung.lingshu.oa.vo.process;

import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 模板详情（ADR 0093/0094）：区分模板层信息与版本清单，最多一个当前生效版本与一个未发布版本。
 */
@Data
@Schema(description = "审批模板详情")
public class ProcessTemplateDetailVo {

    @Schema(description = "模板 id")
    private Long id;

    @Schema(description = "模板名称")
    private String name;

    @Schema(description = "图标路径")
    private String iconUrl;

    @Schema(description = "审批类型 id")
    private Long processTypeId;

    @Schema(description = "审批类型名称")
    private String processTypeName;

    @Schema(description = "模板描述")
    private String description;

    @Schema(description = "模板用途：GENERAL / BUSINESS / UNKNOWN")
    private String purpose;

    @Schema(description = "业务类型（用途为 BUSINESS 时）")
    private String businessType;

    @Schema(description = "模板启停状态")
    private Boolean enabled;

    @Schema(description = "当前生效版本 id")
    private Long currentVersionId;

    @Schema(description = "未发布版本 id（最多一个）")
    private Long unpublishedVersionId;

    @Schema(description = "模板用途或版本关系是否需核实")
    private Boolean purposeReviewRequired;

    @Schema(description = "核实提示")
    private String purposeReviewMessage;

    @Schema(description = "模板用途是否已锁定（首次发布后固定；待核实模板确认一次前不锁定）")
    private Boolean purposeLocked;

    @Schema(description = "未发布版本的最近一条预约发布（待执行锁定/失败提醒/已执行/已取消）")
    private ProcessTemplatePublishScheduleVo publishSchedule;

    @Schema(description = "版本清单")
    private List<ProcessTemplate> versions;
}
