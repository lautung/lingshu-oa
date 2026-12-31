package com.lautung.lingshu.oa.process.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.process.fragment.ProcessFragmentService;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.process.ProcessFragmentInsertRequest;
import com.lautung.lingshu.oa.vo.process.ProcessFragmentSaveRequest;
import com.lautung.lingshu.oa.vo.process.ProcessFragmentSummaryVo;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 审批流程片段（#609，审批二期 P8a）：列表读走审批模板页授予；保存/修改/删除/插入沿用
 * 模板设计权限（add 或 edit 任一按钮点，与模板设置页设计入口同口径）。插入为设计变换，
 * 不落库，目标模板仍按正常保存/发布流程执行修订、冻结与模拟校验。
 */
@RestController
@RequestMapping(value = "/admin/process/processTemplate/fragments")
public class OaProcessFragmentController {

    private final ProcessFragmentService fragmentService;

    public OaProcessFragmentController(ProcessFragmentService fragmentService) {
        this.fragmentService = fragmentService;
    }

    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "流程片段列表（分页摘要）")
    @GetMapping
    public Result list(@RequestParam(value = "page", required = false, defaultValue = "1") Long page,
                       @RequestParam(value = "limit", required = false, defaultValue = "20") Long limit) {
        Page<ProcessFragmentSummaryVo> pageParam = PageWindow.of(page, limit);
        return Result.ok(fragmentService.list(pageParam));
    }

    @BackofficeCheck("/system/processSet/processTemplate")
    @Operation(summary = "流程片段详情")
    @GetMapping("{id}")
    public Result detail(@PathVariable Long id) {
        return Result.ok(fragmentService.detail(id));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate",
            permission = {"process:template:add", "process:template:edit"})
    @OperLog(title = "审批模板·保存流程片段", businessType = BusinessType.CREATE)
    @Operation(summary = "保存流程片段")
    @PostMapping
    public Result save(@Valid @RequestBody ProcessFragmentSaveRequest request) {
        return Result.ok(fragmentService.save(request, LoginUserInfoHelper.getUserId()));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate",
            permission = {"process:template:add", "process:template:edit"})
    @OperLog(title = "审批模板·修改流程片段", businessType = BusinessType.UPDATE)
    @Operation(summary = "修改流程片段")
    @PutMapping("{id}")
    public Result update(@PathVariable Long id,
                         @Valid @RequestBody ProcessFragmentSaveRequest request) {
        return Result.ok(fragmentService.update(id, request));
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate",
            permission = {"process:template:add", "process:template:edit"})
    @OperLog(title = "审批模板·删除流程片段", businessType = BusinessType.DELETE)
    @Operation(summary = "删除流程片段")
    @DeleteMapping("{id}")
    public Result delete(@PathVariable Long id) {
        fragmentService.delete(id);
        return Result.ok();
    }

    @BackofficeCheck(value = "/system/processSet/processTemplate",
            permission = {"process:template:add", "process:template:edit"})
    @OperLog(title = "审批模板·插入流程片段", businessType = BusinessType.UPDATE)
    @Operation(summary = "插入流程片段（独立副本）")
    @PostMapping("{id}/insert")
    public Result insert(@PathVariable Long id,
                         @Valid @RequestBody ProcessFragmentInsertRequest request) {
        return Result.ok(fragmentService.insert(id, request));
    }
}
