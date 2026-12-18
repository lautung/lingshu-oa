package com.lautung.lingshu.oa.auth.controller;

import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.vo.system.SysPostQueryVo;
import com.lautung.lingshu.oa.vo.system.SysPostSaveRequest;
import com.lautung.lingshu.oa.vo.system.SysPostUpdateRequest;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
 * 岗位管理（#248）：读走页面授予，三个写动作各要按钮点；删除保护在 service。
 * 岗位只是职务标签，不产生授权、不参与审批分配、不套数据范围。
 */
@Tag(name = "岗位管理接口")
@RestController
@RequestMapping("/admin/system/sysPost")
public class SysPostController {

    @Autowired
    private SysPostService sysPostService;

    @BackofficeCheck("/system/sysPost")
    @Operation(summary = "岗位分页查询")
    @GetMapping("{page}/{limit}")
    public Result pageQueryPost(@PathVariable Long page,
                                @PathVariable Long limit,
                                SysPostQueryVo sysPostQueryVo) {
        Page<SysPost> pageParam = PageWindow.of(page, limit);

        IPage<SysPost> pageModel = sysPostService.findPostPage(pageParam, sysPostQueryVo);
        return Result.ok(pageModel);
    }

    @BackofficeCheck(value = "/system/sysPost", permission = "system:post:add")
    @Operation(summary = "新增岗位")
    @OperLog(title = "岗位·新增", businessType = BusinessType.CREATE)
    @PostMapping("save")
    public Result save(@Valid @RequestBody SysPostSaveRequest request) {
        sysPostService.save(request.toEntity());
        return Result.ok();
    }

    @BackofficeCheck(value = "/system/sysPost", permission = "system:post:edit")
    @Operation(summary = "修改岗位")
    @OperLog(title = "岗位·修改", businessType = BusinessType.UPDATE)
    @PutMapping("update")
    public Result update(@Valid @RequestBody SysPostUpdateRequest request) {
        sysPostService.updatePost(request.toEntity());
        return Result.ok();
    }

    @BackofficeCheck(value = "/system/sysPost", permission = "system:post:remove")
    @Operation(summary = "删除岗位")
    @OperLog(title = "岗位·删除", businessType = BusinessType.DELETE)
    @DeleteMapping("remove/{id}")
    public Result remove(@PathVariable Long id) {
        sysPostService.removePost(id);
        return Result.ok();
    }
}
