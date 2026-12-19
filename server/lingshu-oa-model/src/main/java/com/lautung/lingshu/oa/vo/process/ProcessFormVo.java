package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

@Data
@Schema(description = "流程表单")
public class ProcessFormVo {

	@Schema(description = "审批模板id")
	@NotNull(message = "审批模板不能为空")
	private Long processTemplateId;

	@Schema(description = "审批类型id（兼容字段：服务端按模板推导，不信任客户端值）")
	private Long processTypeId;

	@Schema(description = "表单值")
	private String formValues;

	@Schema(description = "附件草稿标识")
	private String attachmentDraftId;

	@Schema(description = "本次发起绑定的附件 id")
	private List<Long> attachmentIds;

	@Schema(description = "发起时抄送的用户 id")
	private List<Long> ccUserIds;

	@Schema(description = "发起提交标识，同一次提交重复送达时相同；缺省表示不去重")
	private String idempotencyKey;

}
