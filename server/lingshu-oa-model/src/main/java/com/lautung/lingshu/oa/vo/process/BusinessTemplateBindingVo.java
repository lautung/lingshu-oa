package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 业务类型当前生效绑定读模型（#567，ADR 0093）：指向模板层，不是某个版本。
 */
@Data
@Schema(description = "业务审批模板绑定详情")
public class BusinessTemplateBindingVo {

    @Schema(description = "业务类型")
    private String businessType;

    @Schema(description = "绑定的审批模板（模板层）id")
    private Long templateId;

    @Schema(description = "绑定的审批模板名称")
    private String templateName;

    @Schema(description = "模板当前生效版本 id")
    private Long currentVersionId;

    @Schema(description = "模板启停状态")
    private Boolean enabled;
}
