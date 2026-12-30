package com.lautung.lingshu.oa.model.process;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/** Backend-only proof tying a frozen template to its immutable archive and exact engine definition. */
@Data
@TableName("oa_process_template_publication")
public class ProcessTemplatePublication implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("process_template_id")
    private Long processTemplateId;

    @TableField("artifact_path")
    private String artifactPath;

    @TableField("artifact_sha256")
    private String artifactSha256;

    @TableField("process_definition_key")
    private String processDefinitionKey;

    @TableField("deployment_id")
    private String deploymentId;

    @TableField("process_definition_id")
    private String processDefinitionId;

    /** 发布人用户 id（#582）：由发布请求的操作者记录，服务内直接调用可为空。 */
    @TableField("published_by")
    private Long publishedBy;

    /** 发布人确认的风险警告 code 列表 JSON（#582）；无警告时为 "[]"。 */
    @TableField("confirmed_warnings")
    private String confirmedWarnings;

    /** 作为发布依据的成功模拟记录 id（#582，仅可视化版本）。 */
    @TableField("simulation_id")
    private Long simulationId;

    /** 作为发布依据的模拟内容指纹（#582，仅可视化版本）。 */
    @TableField("content_fingerprint")
    private String contentFingerprint;

    /** 发布人填写的发布说明（#583）。 */
    @TableField("release_note")
    private String releaseNote;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;
}
