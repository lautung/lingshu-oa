package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;
import java.util.Map;

/**
 * 审批模拟场景（#605）：模板/版本维度保存的手填测试数据与模拟申请人，附最近一次运行摘要。
 */
@Data
@Schema(description = "审批模板模拟场景")
public class SimulationScenarioVo {

    @Schema(description = "场景 id")
    private Long id;

    @Schema(description = "所属模板层 id")
    private Long templateId;

    @Schema(description = "保存时模板版本 id")
    private Long templateVersionId;

    @Schema(description = "场景名称")
    private String name;

    @Schema(description = "模拟申请人 id")
    private Long applicantId;

    @Schema(description = "模拟申请人姓名（数据范围内才返回）")
    private String applicantName;

    @Schema(description = "模拟申请人部门 id（数据范围内才返回）")
    private Long applicantDeptId;

    @Schema(description = "模拟申请人部门名称（数据范围内才返回）")
    private String applicantDeptName;

    @Schema(description = "手填测试数据")
    private Map<String, Object> testData;

    @Schema(description = "最近一次运行记录 id")
    private Long lastSimulationId;

    @Schema(description = "最近一次运行针对的模板版本 id")
    private Long lastTemplateVersionId;

    @Schema(description = "最近一次运行的内容指纹")
    private String lastContentFingerprint;

    @Schema(description = "最近一次运行是否成功")
    private Boolean lastSuccess;

    @Schema(description = "最近一次运行失败原因")
    private String lastError;

    @Schema(description = "最近一次运行时间")
    private Date lastRunTime;

    @Schema(description = "场景创建时间")
    private Date createTime;
}
