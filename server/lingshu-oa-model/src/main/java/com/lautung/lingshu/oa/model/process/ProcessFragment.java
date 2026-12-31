package com.lautung.lingshu.oa.model.process;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 审批流程片段（#609，审批二期 P8a）：保存的连续审批节点或条件分支结构快照。
 * 片段只存结构 JSON，不引用子流程；插入目标模板时生成全新标识的独立副本。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "审批流程片段")
@TableName("oa_process_fragment")
public class ProcessFragment extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "片段名称")
    @TableField("name")
    private String name;

    @Schema(description = "片段结构定义（JSON，与可视化设计定义同形）")
    @TableField("definition")
    private String definition;

    @Schema(description = "保存人用户 id")
    @TableField("created_by")
    private Long createdBy;
}
