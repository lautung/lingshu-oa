package com.lautung.lingshu.oa.model.process;

import com.lautung.lingshu.oa.model.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

@Data
@Schema(description = "ProcessTemplate")
@TableName("oa_process_template")
public class ProcessTemplate extends BaseEntity {

	private static final long serialVersionUID = 1L;

	@Schema(description = "所属模板 id")
	@TableField("template_id")
	private Long templateId;

	@Schema(description = "版本号（模板内递增，1 起始）")
	@TableField("version_no")
	private Integer versionNo;

	@Schema(description = "流程来源：UPLOAD / VISUAL")
	@TableField("process_source")
	private String processSource;

	@Schema(description = "设计定义（可视化版本的唯一编辑依据）")
	@TableField("design_definition")
	private String designDefinition;

	@Schema(description = "恢复来源版本 id（从历史版本恢复生成的版本才有）")
	@TableField("restored_from_version_id")
	private Long restoredFromVersionId;

	@Schema(description = "恢复来源版本号（从历史版本恢复生成的版本才有）")
	@TableField("restored_from_version_no")
	private Integer restoredFromVersionNo;

	@Schema(description = "修订号（保存与发布乐观锁核对，成功后递增）")
	@TableField("revision")
	private Integer revision;

	@Schema(description = "当前版本的审批人规则（详情/版本列表只读展示）")
	@TableField(exist = false)
	private List<ProcessApproverRule> approverRules;

	@Schema(description = "模板用途：GENERAL / BUSINESS / UNKNOWN")
	@TableField(exist = false)
	private String templatePurpose;

	@Schema(description = "业务类型（模板用途为 BUSINESS 时）")
	@TableField(exist = false)
	private String templateBusinessType;

	@Schema(description = "模板启停状态")
	@TableField(exist = false)
	private Boolean templateEnabled;

	@Schema(description = "模板当前生效版本 id")
	@TableField(exist = false)
	private Long templateCurrentVersionId;

	@Schema(description = "该版本的最近一条预约发布（待执行锁定/失败提醒/已执行/已取消）")
	@TableField(exist = false)
	private com.lautung.lingshu.oa.vo.process.ProcessTemplatePublishScheduleVo publishSchedule;

	@Schema(description = "是否为当前生效版本")
	@TableField(exist = false)
	private Boolean currentVersion;

	@Schema(description = "模板用途或版本关系是否需核实")
	@TableField(exist = false)
	private Boolean purposeReviewRequired;

	@Schema(description = "模板用途或版本关系核实提示")
	@TableField(exist = false)
	private String purposeReviewMessage;

	@Schema(description = "模板用途是否已锁定（首次发布后固定；待核实模板确认一次前不锁定）")
	@TableField(exist = false)
	private Boolean purposeLocked;

	@Schema(description = "同一模板的版本清单（详情读取时返回）")
	@TableField(exist = false)
	private List<ProcessTemplate> versions;

	@Schema(description = "模板名称")
	@TableField("name")
	private String name;

	@Schema(description = "图标路径")
	@TableField("icon_url")
	private String iconUrl;

	@Schema(description = "processTypeId")
	@TableField("process_type_id")
	private Long processTypeId;

	@Schema(description = "表单属性")
	@TableField("form_props")
	private String formProps;

	@Schema(description = "表单选项")
	@TableField("form_options")
	private String formOptions;

	@Schema(description = "描述")
	@TableField("description")
	private String description;

	@Schema(description = "流程定义key")
	@TableField("process_definition_key")
	private String processDefinitionKey;

	@Schema(description = "流程定义上传路process_model_id")
	@TableField("process_definition_path")
	private String processDefinitionPath;

	@Schema(description = "流程定义模型id")
	@TableField("process_model_id")
	private String processModelId;

	@Schema(description = "状态")
	@TableField("status")
	private Integer status;

	@TableField(exist = false)
	private String processTypeName;

	@Schema(description = "当前是否可发起")
	@TableField(exist = false)
	private Boolean availableForInitiation;

	@Schema(description = "暂不可发起原因")
	@TableField(exist = false)
	private String availabilityMessage;
}
