package com.lautung.lingshu.oa.process.controller;


import com.lautung.lingshu.oa.auth.datascope.DataScopeResolver;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.process.ProcessQueryVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.beans.factory.annotation.Autowired;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

import org.springframework.web.bind.annotation.RestController;

/**
 * <p>
 * 审批类型 前端控制器
 * </p>
 *
 * @since 2023-02-14
 */
@RestController
@RequestMapping(value = "/admin/process")
public class OaProcessController {

    @Autowired
    private ApprovalListReader approvalListReader;

    @Autowired
    private DataScopeResolver dataScopeResolver;

    //审批管理列表（配置实例查询：与办事列表同一读 module，#181）
    @BackofficeCheck("/system/processMgr/process")
    @Operation(summary = "获取分页列表")
    @GetMapping("{page}/{limit}")
    public Result index(@PathVariable Long page,
                        @PathVariable Long limit,
                        ProcessQueryVo processQueryVo) {
        validateTimeRange(processQueryVo);
        Page<ProcessVo> pageParam = PageWindow.of(page, limit);
        // 数据范围按发起人解析（ADR 0053/0057）；解析失败（无角色/无部门）是零行，不是全部。
        DataScope scope = dataScopeResolver.resolve(LoginUserInfoHelper.getUserId());
        IPage<ProcessVo> pageModel =
                approvalListReader.instanceQuery(pageParam, processQueryVo, scope);
        return Result.ok(pageModel);
    }

    private void validateTimeRange(ProcessQueryVo query) {
        try {
            query.validateTimeRange();
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(201, invalid.getMessage());
        }
    }
}
