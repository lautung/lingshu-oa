package com.lautung.lingshu.oa.hr.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.hr.service.HrTransferService;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.hr.HrApplySubmitRequest;
import com.lautung.lingshu.oa.vo.hr.HrTransferQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrTransferSaveRequest;
import com.lautung.lingshu.oa.vo.hr.HrTransferUpdateRequest;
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
 * 调岗单（#379，ADR 0071 §调岗单）：读判页面 {@code /business/hr/employee}（单据挂在员工详情，
 * 不新增列表页），写另挂 {@code hr:employee:transfer} 并记操作日志（ADR 0054）。
 *
 * <p>全部读写按目标员工套五档数据范围（部门列取单据上的员工部门快照、本人列取员工账号快照），
 * 范围外一律 201「调岗单不存在」/「员工档案不存在」，不能靠 ID 绕过。
 */
@Tag(name = "调岗单接口")
@RestController
@RequestMapping("/admin/hr/transfer")
public class HrTransferController {

    @Autowired
    private HrTransferService hrTransferService;

    @Autowired
    private DataScopeProvider dataScopeProvider;

    @BackofficeCheck("/business/hr/employee")
    @Operation(summary = "某员工的调岗单（只读）")
    @GetMapping("by-employee/{employeeId}")
    public Result byEmployee(@PathVariable Long employeeId, HrTransferQueryVo queryVo) {
        return Result.ok(hrTransferService.byEmployee(employeeId, queryVo, scope()));
    }

    @BackofficeCheck("/business/hr/employee")
    @Operation(summary = "调岗单详情")
    @GetMapping("get/{id}")
    public Result get(@PathVariable Long id) {
        return Result.ok(hrTransferService.detail(id, scope()));
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:transfer")
    @Operation(summary = "保存调岗单草稿")
    @OperLog(title = "人事·保存调岗单", businessType = BusinessType.CREATE)
    @PostMapping("save")
    public Result save(@Valid @RequestBody HrTransferSaveRequest request) {
        return Result.ok(hrTransferService.saveDraft(request, scope()));
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:transfer")
    @Operation(summary = "修改调岗单（仅草稿/拒绝/撤回）")
    @OperLog(title = "人事·修改调岗单", businessType = BusinessType.UPDATE)
    @PutMapping("update")
    public Result update(@Valid @RequestBody HrTransferUpdateRequest request) {
        return Result.ok(hrTransferService.updateDraft(request, scope()));
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:transfer")
    @Operation(summary = "删除调岗单（仅草稿/拒绝/撤回）")
    @OperLog(title = "人事·删除调岗单", businessType = BusinessType.DELETE)
    @DeleteMapping("remove/{id}")
    public Result remove(@PathVariable Long id) {
        hrTransferService.removeDraft(id, scope());
        return Result.ok();
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:transfer")
    @Operation(summary = "提交调岗单（发起审批）")
    @OperLog(title = "人事·提交调岗单", businessType = BusinessType.UPDATE)
    @PostMapping("{id}/submit")
    public Result submit(@PathVariable Long id, @Valid @RequestBody HrApplySubmitRequest request) {
        return Result.ok(hrTransferService.submit(
                id, request.getIdempotencyKey(), LoginUserInfoHelper.getUserId(), scope()));
    }

    private DataScope scope() {
        return dataScopeProvider.resolve(LoginUserInfoHelper.getUserId());
    }
}
