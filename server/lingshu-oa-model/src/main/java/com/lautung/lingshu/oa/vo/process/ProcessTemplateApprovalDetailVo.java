package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 审批详情里展示的模板版本投影（review #587）：只暴露该审批绑定版本的表单与展示字段，
 * 不包含版本清单、其他版本/未发布草稿、设计定义、审批人规则或内部存储路径。
 */
@Data
@Schema(description = "审批详情模板版本")
public class ProcessTemplateApprovalDetailVo {

    @Schema(description = "审批绑定版本 id")
    private Long id;

    @Schema(description = "所属模板 id")
    private Long templateId;

    @Schema(description = "版本号")
    private Integer versionNo;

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

    @Schema(description = "表单属性")
    private String formProps;

    @Schema(description = "表单选项")
    private String formOptions;

    @Schema(description = "版本状态")
    private Integer status;
}
