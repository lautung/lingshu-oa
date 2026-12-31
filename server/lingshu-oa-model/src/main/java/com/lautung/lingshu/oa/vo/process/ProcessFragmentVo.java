package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;

/**
 * 审批流程片段（#609）：含完整结构定义，供前端解析后插入目标模板设计。
 */
@Data
@Schema(description = "审批流程片段")
public class ProcessFragmentVo {

    @Schema(description = "片段 id")
    private Long id;

    @Schema(description = "片段名称")
    private String name;

    @Schema(description = "片段节点摘要（审批节点数/条件分支数）")
    private String summary;

    @Schema(description = "片段结构定义（JSON）")
    private String definition;

    @Schema(description = "保存人用户 id")
    private Long createdBy;

    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "更新时间")
    private Date updateTime;
}
