package com.lautung.lingshu.oa.process.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.cc.CarbonCopyRecipient;
import com.lautung.lingshu.oa.process.exception.ApprovalExceptionService;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.process.ApprovalExceptionReassignRequest;
import com.lautung.lingshu.oa.vo.process.ApprovalExceptionVo;
import com.lautung.lingshu.oa.vo.process.ApprovalReassignRecordVo;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 审批异常清单与受限改派（#602，P4b）：独立页面授予，按操作者数据范围读取；
 * 改派动作另需独立按钮点 {@code process:exception:reassign}，不包含管理员代审。
 */
@RestController
@RequestMapping(value = "/admin/process/exception")
public class OaProcessExceptionController {

    @Autowired
    private ApprovalExceptionService exceptionService;

    @Autowired
    private SysUserService sysUserService;

    @BackofficeCheck("/system/processMgr/exception")
    @Operation(summary = "审批异常清单")
    @GetMapping("{page}/{limit}")
    public Result index(@PathVariable Long page, @PathVariable Long limit) {
        Page<ApprovalExceptionVo> pageParam = PageWindow.of(page, limit);
        return Result.ok(exceptionService.list(pageParam, currentUser()));
    }

    @BackofficeCheck("/system/processMgr/exception")
    @Operation(summary = "改派留痕")
    @GetMapping("reassignments/{page}/{limit}")
    public Result reassignments(@PathVariable Long page, @PathVariable Long limit) {
        Page<ApprovalReassignRecordVo> pageParam = PageWindow.of(page, limit);
        IPage<ApprovalReassignRecordVo> pageModel = exceptionService.reassignments(pageParam, currentUser());
        return Result.ok(pageModel);
    }

    @BackofficeCheck(value = "/system/processMgr/exception", permission = "process:exception:reassign")
    @Operation(summary = "改派目标候选")
    @GetMapping("targets/{processId}")
    public Result targets(@PathVariable Long processId,
                          @RequestParam(value = "keyword", required = false) String keyword) {
        List<CarbonCopyRecipient> targets = exceptionService.targets(currentUser(), processId, keyword);
        return Result.ok(targets);
    }

    @BackofficeCheck(value = "/system/processMgr/exception", permission = "process:exception:reassign")
    @OperLog(title = "审批异常·改派", businessType = BusinessType.UPDATE)
    @Operation(summary = "受限改派")
    @PostMapping("reassign")
    public Result reassign(@Valid @RequestBody ApprovalExceptionReassignRequest request) {
        exceptionService.reassign(currentUser(), request);
        return Result.ok();
    }

    private SysUser currentUser() {
        return sysUserService.getById(LoginUserInfoHelper.getUserId());
    }
}
