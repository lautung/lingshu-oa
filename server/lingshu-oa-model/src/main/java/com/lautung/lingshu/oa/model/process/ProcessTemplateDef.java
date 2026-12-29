package com.lautung.lingshu.oa.model.process;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 审批模板（ADR 0093/0094）：管理基本信息、用途、启停与当前生效版本；
 * 具体表单/流程/审批人配置由 {@link ProcessTemplate} 作为版本行承载。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "审批模板")
@TableName("oa_process_template_def")
public class ProcessTemplateDef extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "模板名称")
    @TableField("name")
    private String name;

    @Schema(description = "图标路径")
    @TableField("icon_url")
    private String iconUrl;

    @Schema(description = "审批类型id")
    @TableField("process_type_id")
    private Long processTypeId;

    @Schema(description = "描述")
    @TableField("description")
    private String description;

    @Schema(description = "模板用途：GENERAL / BUSINESS / UNKNOWN")
    @TableField("purpose")
    private String purpose;

    @Schema(description = "业务类型（用途为 BUSINESS 时）")
    @TableField(value = "business_type", updateStrategy = FieldStrategy.ALWAYS)
    private String businessType;

    @Schema(description = "启停状态：1 启用 / 0 停用")
    @TableField("enabled")
    private Integer enabled;

    @Schema(description = "当前生效版本 id")
    @TableField("current_version_id")
    private Long currentVersionId;
}
