package com.lautung.lingshu.oa.model.process;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 审批异常阻断记录（#602，P4b）：审批人解析失败（组织缺员/备用审批人失效/自审阻断）时
 * 记录阻塞的审批、节点与原因，供授权管理员在数据范围内查看；修复组织后重试成功即置为
 * RESOLVED。发起阶段阻断没有存活审批行（process_id 为空），保留 applicant_id 与
 * process_template_id 供数据范围与重试识别。
 */
@Data
@Schema(description = "审批异常阻断记录")
@TableName("oa_process_exception")
public class ProcessException extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "审批 id（发起阶段阻断为空）")
    @TableField("process_id")
    private Long processId;

    @Schema(description = "审批模板版本 id")
    @TableField("process_template_id")
    private Long processTemplateId;

    @Schema(description = "申请人用户 id")
    @TableField("applicant_id")
    private Long applicantId;

    @Schema(description = "阻断阶段：START 发起 / MIDWAY 中途处理")
    @TableField("phase")
    private String phase;

    @Schema(description = "阻塞节点 id")
    @TableField("node_id")
    private String nodeId;

    @Schema(description = "阻塞节点展示名（第 N 步 / 节点名）")
    @TableField("node_name")
    private String nodeName;

    @Schema(description = "阻塞原因")
    @TableField("reason")
    private String reason;

    @Schema(description = "状态：OPEN 待处理 / RESOLVED 已恢复")
    @TableField("status")
    private String status;
}
