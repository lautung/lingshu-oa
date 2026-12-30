package com.lautung.lingshu.oa.process.controller.api;

import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessType;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.OaProcessService;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.process.cc.CarbonCopyService;
import com.lautung.lingshu.oa.process.cc.CarbonCopyRecipient;
import com.lautung.lingshu.oa.vo.process.AddSignVo;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import com.lautung.lingshu.oa.vo.process.TransferVo;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Tag(name = "审批流管理")
@RestController
@RequestMapping(value="/admin/process")
public class ProcessController {

    @Autowired
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private OaProcessService processService;

    @Autowired
    private ApprovalListReader approvalListReader;

    @Autowired
    private SysUserService sysUserService;

    @Autowired
    private CarbonCopyService carbonCopyService;

    @Operation(summary = "待处理")
    @GetMapping("/findPending/{page}/{limit}")
    public Result findPending(
            @Parameter(name = "page", description = "当前页码", required = true)
            @PathVariable Long page,
            @Parameter(name = "limit", description = "每页记录数", required = true)
            @PathVariable Long limit) {
        Page<ProcessVo> pageParam = PageWindow.of(page, limit);
        IPage<ProcessVo> pageModel = approvalListReader.pending(pageParam, currentUser());
        return Result.ok(pageModel);
    }

    @Operation(summary = "启动流程")
    @PostMapping("/startUp")
    public Result startUp(@Valid @RequestBody ProcessFormVo processFormVo) {
        processService.startUp(currentUser(), processFormVo);
        return Result.ok();
    }

    //获取审批模板数据（办事发起页专用：只暴露已发布模板，未发布模板仍由配置侧按授予读取）
    @GetMapping("getProcessTemplate/{processTemplateId}")
    public Result getProcessTemplate(@PathVariable Long processTemplateId) {
        ProcessTemplate processTemplate = processTemplateService.readForInitiation(processTemplateId);
        if (processTemplate == null
                || !ApprovalTemplateSupport.canInitiate(processTemplate.getStatus())) {
            return Result.ok(null);
        }
        return Result.ok(processTemplate);
    }

    // 按任意版本 id 解析所属模板的当前生效版本（办事发起页旧版本/旧链接核对新版专用，#571）：
    // 只暴露已发布版本，未发布或不存在返回 null；是否可发起由返回行的 availability 字段回答。
    @GetMapping("getCurrentProcessTemplate/{processTemplateId}")
    public Result getCurrentProcessTemplate(@PathVariable Long processTemplateId) {
        ProcessTemplate current = processTemplateService.resolveCurrentVersion(processTemplateId);
        if (current == null || !ApprovalTemplateSupport.canInitiate(current.getStatus())) {
            return Result.ok(null);
        }
        return Result.ok(current);
    }

    @GetMapping("findStartable")
    public Result findStartable() {
        List<ProcessType> list = processTemplateService.findStartable();
        return Result.ok(list);
    }

    //查看审批详情信息
    @GetMapping("show/{id}")
    public Result show(@PathVariable Long id) {
        Map<String,Object> map = processService.show(currentUser(), id);
        return Result.ok(map);
    }

    //审批
    @Operation(summary = "审批")
    @PostMapping("approve")
    public Result approve(@Valid @RequestBody ApprovalVo approvalVo) {
        processService.approve(currentUser(), approvalVo);
        return Result.ok();
    }

    //撤回（办事动作，不挂页面 gate：资格由申请人 + 审批中校验兜底，ADR 0068）
    @Operation(summary = "撤回")
    @PostMapping("withdraw/{processId}")
    public Result withdraw(@PathVariable Long processId) {
        processService.withdraw(currentUser(), processId);
        return Result.ok();
    }

    //催办（办事动作，不挂页面 gate：资格由申请人 + 审批中校验兜底，ADR 0068）
    @Operation(summary = "催办")
    @PostMapping("urge/{processId}")
    public Result urge(@PathVariable Long processId) {
        processService.urge(currentUser(), processId);
        return Result.ok();
    }

    //转办（办事动作，不挂页面 gate：资格由当前处理人 + 目标合法性写前校验兜底，ADR 0068）
    @Operation(summary = "转办")
    @PostMapping("transfer/{processId}")
    public Result transfer(
            @PathVariable Long processId, @Valid @RequestBody TransferVo transferVo) {
        processService.transfer(currentUser(), processId, transferVo);
        return Result.ok();
    }

    //加签（办事动作，不挂页面 gate：资格由当前处理人 + 加签人合法性写前校验兜底，ADR 0068）
    @Operation(summary = "加签")
    @PostMapping("addSign/{processId}")
    public Result addSign(@PathVariable Long processId, @Valid @RequestBody AddSignVo addSignVo) {
        processService.addSign(currentUser(), processId, addSignVo);
        return Result.ok();
    }

    //转办/加签候选目标（办事读，登录即可、可见性由写前校验兜底；排除申请人，排除本人由客户端过滤）
    @Operation(summary = "转办/加签候选目标")
    @GetMapping("actionTargets/{processId}")
    public Result actionTargets(@PathVariable Long processId) {
        return Result.ok(processService.actionTargets(processId));
    }

    @Operation(summary = "已处理")
    @GetMapping("/findProcessed/{page}/{limit}")
    public Result findProcessed(
            @Parameter(name = "page", description = "当前页码", required = true)
            @PathVariable Long page,
            @Parameter(name = "limit", description = "每页记录数", required = true)
            @PathVariable Long limit) {
        Page<ProcessVo> pageParam = PageWindow.of(page, limit);
        IPage<ProcessVo> pageModel = approvalListReader.processed(pageParam, currentUser());
        return Result.ok(pageModel);
    }

    @Operation(summary = "抄送我的")
    @GetMapping("/findCarbonCopied/{page}/{limit}")
    public Result findCarbonCopied(
            @Parameter(name = "page", description = "当前页码", required = true)
            @PathVariable Long page,
            @Parameter(name = "limit", description = "每页记录数", required = true)
            @PathVariable Long limit) {
        Page<ProcessVo> pageParam = PageWindow.of(page, limit);
        return Result.ok(approvalListReader.carbonCopied(pageParam, currentUser()));
    }

    @Operation(summary = "发起抄送人选项",
            description = "返回启用未删用户（id + 显示名）数组；支持 page/limit 分页窗口（PageWindow 口径），"
                    + "默认第 1 页、200 条，上限 500 条；对外仍是数组形状。")
    @GetMapping("/carbonCopyRecipients")
    public Result carbonCopyRecipients(
            @Parameter(description = "页码，从 1 开始，默认 1")
            @RequestParam(required = false) Long page,
            @Parameter(description = "每页记录数，默认 200，上限 500")
            @RequestParam(required = false) Long limit) {
        Page<CarbonCopyRecipient> pageParam = PageWindow.of(
                page == null ? 1L : page,
                limit == null ? (long) CarbonCopyService.DEFAULT_RECIPIENT_LIMIT : limit);
        List<CarbonCopyRecipient> recipients = carbonCopyService.findRecipients(
                currentUser().getId(), PageWindow.offset(pageParam), pageParam.getSize());
        return Result.ok(recipients);
    }

    @Operation(summary = "已发起")
    @GetMapping("/findStarted/{page}/{limit}")
    public Result findStarted(
            @Parameter(name = "page", description = "当前页码", required = true)
            @PathVariable Long page,
            @Parameter(name = "limit", description = "每页记录数", required = true)
            @PathVariable Long limit) {
        Page<ProcessVo> pageParam = PageWindow.of(page, limit);
        IPage<ProcessVo> pageModel = approvalListReader.started(pageParam, currentUser());
        return Result.ok(pageModel);
    }

    @GetMapping("getCurrentUser")
    public Result getCurrentUser() {
        Map<String,Object> map = sysUserService.getCurrentUser();
        return Result.ok(map);
    }

    private SysUser currentUser() {
        return sysUserService.getById(LoginUserInfoHelper.getUserId());
    }
}
