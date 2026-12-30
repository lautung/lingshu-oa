package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 发布检查结果（#582，ADR 0095）：服务端按已保存未发布版本重新计算的阻断错误、风险警告、
 * 普通提示、统计与模拟覆盖；发布与前端发布检查共用同一份判定。
 */
@Data
@Schema(description = "审批模板发布检查结果")
public class PublishCheckVo {

    @Schema(description = "被检查的模板版本 id")
    private Long versionId;

    @Schema(description = "所属模板层 id")
    private Long templateId;

    @Schema(description = "版本号")
    private Integer versionNo;

    @Schema(description = "检查时的修订")
    private Integer revision;

    @Schema(description = "流程来源：VISUAL / UPLOAD")
    private String processSource;

    @Schema(description = "阻断错误清空且警告已确认/无需确认时是否可发布")
    private boolean canPublish;

    @Schema(description = "是否具备当前内容的有效成功模拟（上传版本免模拟，恒为 true）")
    private boolean simulationValid;

    @Schema(description = "当前内容指纹（可视化版本）")
    private String contentFingerprint;

    @Schema(description = "作为发布依据的成功模拟记录 id（如有）")
    private Long simulationId;

    @Schema(description = "作为发布依据的成功模拟时间（如有）")
    private Date simulationTime;

    @Schema(description = "阻断错误（必须修复，不可绕过）")
    private List<PublishCheckIssueVo> blocking = new ArrayList<>();

    @Schema(description = "风险警告（发布人须逐项确认）")
    private List<PublishCheckIssueVo> warnings = new ArrayList<>();

    @Schema(description = "普通提示")
    private List<PublishCheckIssueVo> infos = new ArrayList<>();

    @Schema(description = "节点/最长路径/分支统计")
    private PublishCheckStatsVo stats = new PublishCheckStatsVo();

    @Schema(description = "分支覆盖情况（可视化版本）")
    private PublishCheckCoverageVo coverage;

    @Schema(description = "当前警告集合的确认指纹（确认项与当前警告不匹配时拒绝发布）")
    private String warningFingerprint;

    @Schema(description = "与当前生效版本的业务语义差异报告（#583）")
    private VersionDiffVo diff;
}
