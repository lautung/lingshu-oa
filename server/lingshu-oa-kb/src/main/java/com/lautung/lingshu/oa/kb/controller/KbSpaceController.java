package com.lautung.lingshu.oa.kb.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.kb.service.KbSpaceService;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.kb.KbSpaceSaveRequest;
import com.lautung.lingshu.oa.vo.kb.KbSpaceUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台知识空间管理（#393，ADR 0081）：页面 {@code /business/kb/spaces}，
 * 写动作分别挂 {@code kb:space:add|edit|archive|remove} 并记操作日志；不套 DataScope。
 */
@Tag(name = "知识空间管理接口")
@RestController
@RequestMapping("/admin/kb/spaces")
public class KbSpaceController {

    private final KbSpaceService spaceService;

    public KbSpaceController(KbSpaceService spaceService) {
        this.spaceService = spaceService;
    }

    @BackofficeCheck("/business/kb/spaces")
    @Operation(summary = "知识空间列表（含已归档）")
    @GetMapping
    public Result list() {
        return Result.ok(spaceService.listAll());
    }

    @BackofficeCheck("/business/kb/spaces")
    @Operation(summary = "启用用户列表（选择初始空间管理员）")
    @GetMapping("users")
    public Result users() {
        return Result.ok(spaceService.listEnabledUsers());
    }

    @BackofficeCheck(value = "/business/kb/spaces", permission = "kb:space:add")
    @Operation(summary = "新建知识空间")
    @OperLog(title = "知识库·新建空间", businessType = BusinessType.CREATE)
    @PostMapping("save")
    public Result save(@Valid @RequestBody KbSpaceSaveRequest request) {
        return Result.ok(spaceService.save(LoginUserInfoHelper.getUserId(), request));
    }

    @BackofficeCheck(value = "/business/kb/spaces", permission = "kb:space:edit")
    @Operation(summary = "修改知识空间")
    @OperLog(title = "知识库·修改空间", businessType = BusinessType.UPDATE)
    @PutMapping("update")
    public Result update(@Valid @RequestBody KbSpaceUpdateRequest request) {
        return Result.ok(spaceService.update(request));
    }

    @BackofficeCheck(value = "/business/kb/spaces", permission = "kb:space:archive")
    @Operation(summary = "归档/恢复启用知识空间")
    @OperLog(title = "知识库·归档恢复空间", businessType = BusinessType.UPDATE)
    @PostMapping("{id}/status/{status}")
    public Result changeStatus(@PathVariable Long id, @PathVariable Integer status) {
        return Result.ok(spaceService.changeStatus(id, status));
    }

    @BackofficeCheck(value = "/business/kb/spaces", permission = "kb:space:remove")
    @Operation(summary = "删除空知识空间")
    @OperLog(title = "知识库·删除空间", businessType = BusinessType.DELETE)
    @DeleteMapping("remove/{id}")
    public Result remove(@PathVariable Long id) {
        spaceService.remove(id);
        return Result.ok(null);
    }
}
