package com.lautung.lingshu.oa.hr.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.hr.service.HrResignService;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.hr.HrApplySubmitRequest;
import com.lautung.lingshu.oa.vo.hr.HrResignQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrResignSaveRequest;
import com.lautung.lingshu.oa.vo.hr.HrResignUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 离职单（#379，ADR 0071 §离职单）：读判页面 {@code /business/hr/employee}，写另挂
 * {@code hr:employee:resign} 并记操作日志（ADR 0054）。全部读写按目标员工套五档数据范围。
 */
@Tag(name = "离职单接口")
@RestController
@RequestMapping("/admin/hr/resign")
public class HrResignController {

    @Autowired
    private HrResignService hrResignService;

    @Autowired
    private DataScopeProvider dataScopeProvider;

    @BackofficeCheck("/business/hr/employee")
    @Operation(summary = "某员工的离职单（只读）")
    @GetMapping("by-employee/{employeeId}")
    public Result byEmployee(@PathVariable Long employeeId, HrResignQueryVo queryVo) {
        return Result.ok(hrResignService.byEmployee(employeeId, queryVo, scope()));
    }

    @BackofficeCheck("/business/hr/employee")
    @Operation(summary = "离职单详情")
    @GetMapping("get/{id}")
    public Result get(@PathVariable Long id) {
        return Result.ok(hrResignService.detail(id, scope()));
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:resign")
    @Operation(summary = "保存离职单草稿")
    @OperLog(title = "人事·保存离职单", businessType = BusinessType.CREATE)
    @PostMapping("save")
    public Result save(@Valid @RequestBody HrResignSaveRequest request) {
        return Result.ok(hrResignService.saveDraft(request, scope()));
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:resign")
    @Operation(summary = "修改离职单（仅草稿/拒绝/撤回）")
    @OperLog(title = "人事·修改离职单", businessType = BusinessType.UPDATE)
    @PutMapping("update")
    public Result update(@Valid @RequestBody HrResignUpdateRequest request) {
        return Result.ok(hrResignService.updateDraft(request, scope()));
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:resign")
    @Operation(summary = "删除离职单（仅草稿/拒绝/撤回）")
    @OperLog(title = "人事·删除离职单", businessType = BusinessType.DELETE)
    @DeleteMapping("remove/{id}")
    public Result remove(@PathVariable Long id) {
        hrResignService.removeDraft(id, scope());
        return Result.ok();
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:resign")
    @Operation(summary = "提交离职单（发起审批）")
    @OperLog(title = "人事·提交离职单", businessType = BusinessType.UPDATE)
    @PostMapping("{id}/submit")
    public Result submit(@PathVariable Long id, @Valid @RequestBody HrApplySubmitRequest request) {
        return Result.ok(hrResignService.submit(
                id, request.getIdempotencyKey(), LoginUserInfoHelper.getUserId(), scope()));
    }

    private DataScope scope() {
        return dataScopeProvider.resolve(LoginUserInfoHelper.getUserId());
    }
}
