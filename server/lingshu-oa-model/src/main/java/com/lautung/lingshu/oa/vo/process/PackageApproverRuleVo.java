package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 节点上已保存的审批人规则（#610）：来源类型与目标，目标名称按当前组织解析（可能缺失）。 */
@Data
@Schema(description = "审批人规则配置")
public class PackageApproverRuleVo {

    @Schema(description = "审批人来源类型：DEPT_LEADER / OLD_DEPT_LEADER / NEW_DEPT_LEADER / ROLE / POST / USER")
    private String sourceType;

    @Schema(description = "目标 id（角色/岗位/人员）")
    private Long targetId;

    @Schema(description = "目标名称（当前组织解析，可能为空）")
    private String targetName;
}
