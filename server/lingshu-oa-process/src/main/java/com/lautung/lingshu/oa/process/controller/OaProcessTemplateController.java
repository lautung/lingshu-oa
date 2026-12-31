package com.lautung.lingshu.oa.process.controller;


import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.service.OaProcessApproverRuleService;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.process.service.OaProcessTypeService;
import com.lautung.lingshu.oa.process.publication.PublishCheckService;
import com.lautung.lingshu.oa.process.publication.VersionComparisonService;
import com.lautung.lingshu.oa.process.publication.ProcessTemplatePublishScheduleService;
import com.lautung.lingshu.oa.process.publication.ProcessPackageReportService;
import com.lautung.lingshu.oa.process.publication.TemplateArtifactService;
import com.lautung.lingshu.oa.process.simulation.ProcessTemplateSimulationService;
import com.lautung.lingshu.oa.process.simulation.SimulationScenarioService;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.process.ApproverRuleRequest;
import com.lautung.lingshu.oa.vo.process.BusinessTemplateBindingRequest;
import com.lautung.lingshu.oa.vo.process.ProcessTemplateEnabledRequest;
import com.lautung.lingshu.oa.vo.process.ProcessTemplatePublishRequest;
import com.lautung.lingshu.oa.vo.process.ProcessTemplatePublishScheduleRequest;
import com.lautung.lingshu.oa.vo.process.ProcessTemplatePurposeRequest;
import com.lautung.lingshu.oa.vo.process.ProcessTemplateSaveRequest;
import com.lautung.lingshu.oa.vo.process.ProcessTemplateSimulationRequest;
import com.lautung.lingshu.oa.vo.process.ProcessTemplateUpdateRequest;
import com.lautung.lingshu.oa.vo.process.SimulationScenarioSaveRequest;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * 审批模板 前端控制器
 * </p>
 *
 * @since 2023-02-14
 */
@RestController
@RequestMapping(value = "/admin/process/processTemplate")
public class OaProcessTemplateController {

    @Autowired
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private OaProcessApproverRuleService approverRuleService;

    @Autowired
    private OaProcessTypeService processTypeService;

    @Autowired
    private ProcessTemplateSimulationService simulationService;

    @Autowired
    private SimulationScenarioService simulationScenarioService;

    @Autowired
    private PublishCheckService publishCheckService;

    @Autowired
    private VersionComparisonService versionComparisonService;

    @Autowired
    private TemplateArtifactService templateArtifactService;

    @Autowired
    private ProcessTemplatePublishScheduleService publishScheduleService;

    @Autowired
    private ProcessPackageReportService packageReportService;

    //分页查询审批模板
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "获取分页审批模板数据")
    @GetMapping("{page}/{limit}")
    public Result index(@PathVariable Long page,
                        @PathVariable Long limit) {
        Page<ProcessTemplate> pageParam = PageWindow.of(page, limit);
        //分页查询审批模板，把审批类型对应名称查询
        IPage<ProcessTemplate> pageModel =
                processTemplateService.findPage(pageParam);
        return Result.ok(pageModel);
    }

    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "获取")
    @GetMapping("get/{id}")
    public Result get(@PathVariable Long id) {
        ProcessTemplate processTemplate = processTemplateService.read(id);
        return Result.ok(processTemplate);
    }

    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "获取模板详情（模板与版本区分）")
    @GetMapping("template/{templateId}")
    public Result templateDetail(@PathVariable Long templateId) {
        return Result.ok(processTemplateService.readTemplate(templateId));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:add")
    @OperLog(title = "审批模板·新增", businessType = BusinessType.CREATE)
    @Operation(summary = "新增")
    @PostMapping("save")
    public Result save(@Valid @RequestBody ProcessTemplateSaveRequest request) {
        // save 只创建：请求体不给主键，改已有模板走 update（ADR 0034）。
        return Result.ok(processTemplateService.saveUnpublished(request.toEntity()));
    }

    // 创建新版本（修订，ADR 0093，#569）：从当前生效版本复制配置生成未发布版本；原版本继续服务。
    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:edit")
    @OperLog(title = "审批模板·创建新版本", businessType = BusinessType.CREATE)
    @Operation(summary = "创建新版本（修订）")
    @PostMapping("template/{templateId}/revision")
    public Result createRevision(@PathVariable Long templateId) {
        return Result.ok(processTemplateService.createRevision(templateId));
    }

    // 从历史版本恢复（#570，ADR 0093）：复制指定历史版本内容生成新的未发布版本并记录来源；
    // 不切换当前生效版本，恢复内容仍需经正常发布校验后发布为递增的新版本。
    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:edit")
    @OperLog(title = "审批模板·恢复历史版本", businessType = BusinessType.CREATE)
    @Operation(summary = "从历史版本恢复")
    @PostMapping("template/{templateId}/restore/{versionId}")
    public Result restoreVersion(@PathVariable Long templateId, @PathVariable Long versionId) {
        return Result.ok(processTemplateService.restoreVersion(templateId, versionId));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:edit")
    @OperLog(title = "审批模板·修改", businessType = BusinessType.UPDATE)
    @Operation(summary = "修改")
    @PutMapping("update")
    public Result updateById(@Valid @RequestBody ProcessTemplateUpdateRequest request) {
        return Result.ok(processTemplateService.saveUnpublished(request.toEntity()));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:remove")
    @OperLog(title = "审批模板·删除", businessType = BusinessType.DELETE)
    @Operation(summary = "删除")
    @DeleteMapping("remove/{id}")
    public Result remove(@PathVariable Long id) {
        processTemplateService.removeUnpublished(id);
        return Result.ok();
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:upload")
    @OperLog(title = "审批模板·上传流程定义", businessType = BusinessType.CREATE)
    @Operation(summary = "上传流程定义")
    @PostMapping("/uploadProcessDefinition")
    public Result uploadProcessDefinition(@RequestParam("file") MultipartFile file) {
        try {
            OaProcessTemplateService.UploadedProcessDefinition uploaded =
                    processTemplateService.uploadProcessDefinition(file);
            Map<String, Object> map = new HashMap<>();
            map.put("processDefinitionPath", uploaded.processDefinitionPath());
            map.put("processDefinitionKey", uploaded.processDefinitionKey());
            map.put("userTasks", uploaded.userTasks());
            // 流程包结构报告是上传后的附加只读信息（#610）：失败不阻断原有上传结果。
            try {
                map.put("packageReport", packageReportService.reportForUploaded(
                        uploaded.processDefinitionPath(), uploaded.processDefinitionKey()));
            } catch (RuntimeException unavailable) {
                map.put("packageReportError", "流程包结构分析暂不可用");
            }
            return Result.ok(map);
        } catch (IllegalArgumentException e) {
            return Result.fail().message(e.getMessage());
        } catch (IOException e) {
            return Result.fail();
        }
    }

    // 流程包结构分析报告（#610，P8b）：权限与模板读取一致（页面授予），只读不写；
    // 报告列出审批节点、审批人配置、条件分支、并行结构与设计器无法表达的节点及原因。
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "流程包结构分析报告")
    @GetMapping("packageReport/{id}")
    public Result packageReport(@PathVariable Long id) {
        return Result.ok(packageReportService.reportForVersion(id));
    }

    // 审批人规则（ADR 0069，#285）：节点清单 + 当前规则一次读取；保存是未发布模板的整体替换。
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "读取审批人规则配置")
    @GetMapping("/approverRules/{templateId}")
    public Result approverRules(@PathVariable Long templateId) {
        return Result.ok(approverRuleService.readConfig(templateId));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:edit")
    @OperLog(title = "审批模板·保存审批人规则", businessType = BusinessType.UPDATE)
    @Operation(summary = "保存审批人规则（整体替换）")
    @PutMapping("/approverRules/{templateId}")
    public Result replaceApproverRules(
            @PathVariable Long templateId,
            @RequestBody @Valid List<@Valid ApproverRuleRequest> requests) {
        approverRuleService.replaceRules(templateId, requests);
        return Result.ok();
    }

    // 规则目标选项（#286）：模板设置页审批人配置的目标下拉专用只读端点（启用角色 + 启用岗位），
    // 挂审批模板页授予，不借道 /admin/system/sysRole/findAll 与 /admin/system/sysUser/posts。
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "审批人规则目标选项")
    @GetMapping("/ruleTargets")
    public Result ruleTargets() {
        return Result.ok(approverRuleService.findRuleTargets());
    }

    // 审批类型选项（#513）：模板设置页基本信息的类型下拉专用只读端点，挂审批模板页授予，
    // 不借道 /admin/process/processType/findAll（那需要审批类型页权限）。
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "审批类型选项（模板设置页专用）")
    @GetMapping("/typeOptions")
    public Result typeOptions() {
        return Result.ok(processTypeService.listAll());
    }

    // 模板用途确认/修改（#567，ADR 0093）：未发布模板可改；首次发布后固定；UNKNOWN 旧模板确认一次。
    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:edit")
    @OperLog(title = "审批模板·设置用途", businessType = BusinessType.UPDATE)
    @Operation(summary = "设置模板用途")
    @PutMapping("purpose/{templateId}")
    public Result updatePurpose(
            @PathVariable Long templateId,
            @Valid @RequestBody ProcessTemplatePurposeRequest request) {
        return Result.ok(processTemplateService.updatePurpose(
                templateId, request.getPurpose(), request.getBusinessType()));
    }

    // 业务类型 → 模板绑定管理（#567，ADR 0093）：每种业务同时只绑定一个生效模板，换绑原子替换。
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "业务模板绑定列表")
    @GetMapping("businessBindings")
    public Result businessBindings() {
        return Result.ok(processTemplateService.listBusinessBindings());
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:edit")
    @OperLog(title = "审批模板·业务绑定", businessType = BusinessType.UPDATE)
    @Operation(summary = "绑定或换绑业务模板")
    @PutMapping("businessBindings/{businessType}")
    public Result bindBusinessTemplate(
            @PathVariable String businessType,
            @Valid @RequestBody BusinessTemplateBindingRequest request) {
        return Result.ok(processTemplateService.bindBusinessTemplate(
                businessType, request.getTemplateId()));
    }

    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "可绑定业务类型选项")
    @GetMapping("businessTypes")
    public Result businessTypes() {
        return Result.ok(processTemplateService.listBusinessTypes());
    }

    // 模板启停切换（#568，ADR 0093）：停用不影响在途审批与已发布内容；启用须核验发布证据与发起资格。
    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:edit")
    @OperLog(title = "审批模板·切换启停", businessType = BusinessType.UPDATE)
    @Operation(summary = "启用或停用模板")
    @PutMapping("enabled/{templateId}")
    public Result updateEnabled(
            @PathVariable Long templateId,
            @Valid @RequestBody ProcessTemplateEnabledRequest request) {
        return Result.ok(processTemplateService.setEnabled(templateId, request.getEnabled()));
    }

    // 业务条件字段目录（#577，ADR 0094）：表单设置与流程设计按业务类型读取业务模块声明的
    // 可选字段；通用表单仍由客户端从 form_props 提取，这里只暴露业务提供方元数据。
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "业务条件字段目录")
    @GetMapping("conditionFields")
    public Result conditionFields(
            @RequestParam(value = "businessType", required = false) String businessType) {
        return Result.ok(processTemplateService.listConditionFields(businessType));
    }

    // 只读模拟运行（#581，ADR 0095）：设计（add/edit）、模拟（simulate）与发布（publish）分别授权。
    // 模拟申请人受操作者数据范围限制；手填测试数据不读真实业务单据，不产生真实审批/待办/通知。
    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:simulate")
    @Operation(summary = "模拟可选申请人（数据范围内）")
    @GetMapping("simulate/applicants")
    public Result simulateApplicants(
            @RequestParam(value = "keyword", required = false) String keyword) {
        return Result.ok(simulationService.listApplicants(LoginUserInfoHelper.getUserId(), keyword));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:simulate")
    @OperLog(title = "审批模板·模拟运行", businessType = BusinessType.OTHER)
    @Operation(summary = "只读模拟运行")
    @PostMapping("simulate/{id}")
    public Result simulate(@PathVariable Long id,
                           @Valid @RequestBody ProcessTemplateSimulationRequest request) {
        return Result.ok(simulationService.simulate(
                id, request.getApplicantId(), request.getTestData(), LoginUserInfoHelper.getUserId()));
    }

    // 模拟场景与批量重跑（#605，审批二期 P6a）：沿用模拟权限与数据范围；保存手填测试输入与
    // 模拟申请人，修改流程后批量重跑比较路径变化，不读取真实业务单据、不产生真实任务/通知/回写。
    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:simulate")
    @Operation(summary = "模拟场景列表（数据范围内）")
    @GetMapping("simulate/{id}/scenarios")
    public Result listSimulationScenarios(@PathVariable Long id) {
        return Result.ok(simulationScenarioService.listScenarios(
                id, LoginUserInfoHelper.getUserId()));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:simulate")
    @OperLog(title = "审批模板·保存模拟场景", businessType = BusinessType.OTHER)
    @Operation(summary = "保存模拟场景")
    @PostMapping("simulate/{id}/scenarios")
    public Result saveSimulationScenario(@PathVariable Long id,
                                         @Valid @RequestBody SimulationScenarioSaveRequest request) {
        return Result.ok(simulationScenarioService.saveScenario(
                id, request.getName(), request.getApplicantId(), request.getTestData(),
                LoginUserInfoHelper.getUserId()));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:simulate")
    @OperLog(title = "审批模板·批量重跑模拟场景", businessType = BusinessType.OTHER)
    @Operation(summary = "批量重跑模拟场景并比较路径变化")
    @PostMapping("simulate/{id}/scenarios/rerun")
    public Result rerunSimulationScenarios(@PathVariable Long id) {
        return Result.ok(simulationScenarioService.rerunScenarios(
                id, LoginUserInfoHelper.getUserId()));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:simulate")
    @OperLog(title = "审批模板·删除模拟场景", businessType = BusinessType.DELETE)
    @Operation(summary = "删除模拟场景")
    @DeleteMapping("simulate/scenarios/{scenarioId}")
    public Result deleteSimulationScenario(@PathVariable Long scenarioId) {
        simulationScenarioService.deleteScenario(scenarioId, LoginUserInfoHelper.getUserId());
        return Result.ok();
    }

    // 发布检查（#582，ADR 0095）：按已保存未发布版本重新计算阻断/警告/提示、统计与模拟覆盖；
    // 与发布共用同一服务端判定，发布人据此确认警告后发布。
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "发布检查")
    @GetMapping("publishCheck/{id}")
    public Result publishCheck(@PathVariable Long id) {
        return Result.ok(publishCheckService.check(id));
    }

    // 任意两个可视化版本的结构化差异（#606，审批二期 P6b，ADR 0103）：只读、不改动任何版本
    // 或在途申请；权限与模板读取一致（页面授予即可）。
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "比较两个可视化版本差异")
    @GetMapping("versionDiff/{templateId}/{baselineVersionId}/{candidateVersionId}")
    public Result versionDiff(@PathVariable Long templateId,
                              @PathVariable Long baselineVersionId,
                              @PathVariable Long candidateVersionId) {
        return Result.ok(versionComparisonService.compare(
                templateId, baselineVersionId, candidateVersionId));
    }

    // 导出可视化版本生成产物（#583，ADR 0094）：已发布版本返回冻结发布产物，未发布版本按已保存
    // 设计确定性生成；读取前核验发布证据与内容寻址，不重新解释旧设计。
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "导出可视化版本生成产物")
    @GetMapping("exportArtifact/{id}")
    public ResponseEntity<byte[]> exportArtifact(@PathVariable Long id) {
        return zipResponse(templateArtifactService.exportGenerated(id));
    }

    // 下载上传流程原件（#583，ADR 0094）：上传版本返回原始流程 zip，核验内容寻址路径与摘要。
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "下载上传流程原件")
    @GetMapping("downloadOriginal/{id}")
    public ResponseEntity<byte[]> downloadOriginal(@PathVariable Long id) {
        return zipResponse(templateArtifactService.downloadOriginal(id));
    }

    private static ResponseEntity<byte[]> zipResponse(TemplateArtifactService.ArtifactFile file) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + file.fileName() + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .body(file.content());
    }

    //预约发布（#604，审批二期 P5b）：按 UTC+8 预约未发布版本，预约期间锁定该版本；到期复验通过才切换。
    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "读取版本最近一条预约发布")
    @GetMapping("schedule/{id}")
    public Result publishSchedule(@PathVariable Long id) {
        return Result.ok(publishScheduleService.latestForVersion(id));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:publish")
    @OperLog(title = "审批模板·预约发布", businessType = BusinessType.PUBLISH)
    @Operation(summary = "预约发布")
    @PostMapping("schedule/{id}")
    public Result schedulePublish(
            @PathVariable Long id,
            @Valid @RequestBody ProcessTemplatePublishScheduleRequest request) {
        return Result.ok(publishScheduleService.schedule(
                id, request, LoginUserInfoHelper.getUserId()));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:publish")
    @OperLog(title = "审批模板·取消预约发布", businessType = BusinessType.UPDATE)
    @Operation(summary = "取消预约发布")
    @PostMapping("schedule/{id}/cancel")
    public Result cancelPublishSchedule(@PathVariable Long id) {
        return Result.ok(publishScheduleService.cancel(id));
    }

    //部署流程定义（发布）
    @BackofficeCheck(value = "/system/processSet/processTemplate", permission = "process:template:publish")
    @OperLog(title = "审批模板·发布", businessType = BusinessType.PUBLISH)
    @Operation(summary = "发布")
    @PostMapping("/publish/{id}")
    public Result publish(@PathVariable Long id,
                          @Valid @RequestBody ProcessTemplatePublishRequest request) {
        //修改模板发布状态 1 已经发布
        //流程定义部署
        processTemplateService.publish(id, request.getRevision(),
                request.getConfirmedWarnings(), LoginUserInfoHelper.getUserId(),
                request.getReleaseNote());
        return Result.ok();
    }

}

