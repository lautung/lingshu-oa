package com.lautung.lingshu.oa.process.controller;


import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.model.process.ProcessType;
import com.lautung.lingshu.oa.process.service.OaProcessTypeService;
import com.lautung.lingshu.oa.vo.process.ProcessTypeSaveRequest;
import com.lautung.lingshu.oa.vo.process.ProcessTypeUpdateRequest;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * <p>
 * 审批类型 前端控制器
 * </p>
 *
 * @since 2023-02-14
 */
@RestController
@RequestMapping(value = "/admin/process/processType")
public class OaProcessTypeController {

    @Autowired
    private OaProcessTypeService processTypeService;

    //查询所有审批分类
    @BackofficeCheck("/system/processSet/processType")
    @GetMapping("findAll")
    public Result findAll() {
        List<ProcessType> list = processTypeService.listAll();
        return Result.ok(list);
    }

    @BackofficeCheck("/system/processSet/processType")
    @Operation(summary = "获取分页列表")
    @GetMapping("{page}/{limit}")
    public Result index(@PathVariable Long page,
                        @PathVariable Long limit) {
        Page<ProcessType> pageParam = PageWindow.of(page, limit);
        IPage<ProcessType> pageModel = processTypeService.findPage(pageParam);
        return Result.ok(pageModel);
    }

    @BackofficeCheck("/system/processSet/processType")
    @Operation(summary = "获取")
    @GetMapping("get/{id}")
    public Result get(@PathVariable Long id) {
        ProcessType processType = processTypeService.findById(id);
        return Result.ok(processType);
    }

    @BackofficeCheck(value = "/system/processSet/processType", permission = "process:type:add")
    @OperLog(title = "审批类型·新增", businessType = BusinessType.CREATE)
    @Operation(summary = "新增")
    @PostMapping("save")
    public Result save(@Valid @RequestBody ProcessTypeSaveRequest request) {
        processTypeService.save(request.toEntity());
        return Result.ok();
    }

    @BackofficeCheck(value = "/system/processSet/processType", permission = "process:type:edit")
    @OperLog(title = "审批类型·修改", businessType = BusinessType.UPDATE)
    @Operation(summary = "修改")
    @PutMapping("update")
    public Result updateById(@Valid @RequestBody ProcessTypeUpdateRequest request) {
        processTypeService.update(request.toEntity());
        return Result.ok();
    }

    @BackofficeCheck(value = "/system/processSet/processType", permission = "process:type:remove")
    @OperLog(title = "审批类型·删除", businessType = BusinessType.DELETE)
    @Operation(summary = "删除")
    @DeleteMapping("remove/{id}")
    public Result remove(@PathVariable Long id) {
        processTypeService.remove(id);
        return Result.ok();
    }
}

