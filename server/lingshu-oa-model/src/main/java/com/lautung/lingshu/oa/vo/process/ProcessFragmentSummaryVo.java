package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;

/**
 * 审批流程片段列表摘要（#609）：列表只返回摘要字段，不含完整结构定义；
 * 需要完整定义时按 id 读取详情接口。
 */
@Data
@Schema(description = "审批流程片段摘要")
public class ProcessFragmentSummaryVo {

    @Schema(description = "片段 id")
    private Long id;

    @Schema(description = "片段名称")
    private String name;

    @Schema(description = "片段节点摘要（审批节点数/条件分支数）")
    private String summary;

    @Schema(description = "保存人用户 id")
    private Long createdBy;

    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "更新时间")
    private Date updateTime;
}
