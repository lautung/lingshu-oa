package com.lautung.lingshu.oa.hr.controller;

import com.lautung.lingshu.oa.auth.service.SysDeptService;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.hr.service.HrContractService;
import com.lautung.lingshu.oa.hr.service.HrEmployeeService;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.hr.HrContractQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrContractRenewRequest;
import com.lautung.lingshu.oa.vo.hr.HrContractSaveRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 劳动合同（#378，ADR 0071 §劳动合同）：读写都判页面 {@code /business/hr/contract}；
 * 写动作分别挂 {@code hr:contract:add|renew|terminate} 按钮点并记操作日志（ADR 0054）。
 *
 * <p>读端点只判本页授予、不借道员工页：人事管理员可能只有合同页的授予。
 * 列表/详情/按员工读与员工候选都套五档数据范围（部门列取关联员工<em>当前</em>
 * {@code hr_employee.dept_id}、本人列取 {@code hr_employee.user_id}），
 * 范围外的 ID 与写目标一律 201「劳动合同不存在」/「员工档案不存在」。
 */
@Tag(name = "劳动合同接口")
@RestController
@RequestMapping("/admin/hr/contract")
public class HrContractController {

    @Autowired
    private HrContractService hrContractService;

    @Autowired
    private HrEmployeeService hrEmployeeService;

    @Autowired
    private SysDeptService sysDeptService;

    @Autowired
    private DataScopeProvider dataScopeProvider;

    @BackofficeCheck("/business/hr/contract")
    @Operation(summary = "劳动合同分页查询")
    @GetMapping("{page}/{limit}")
    public Result pageQuery(@PathVariable Long page,
                            @PathVariable Long limit,
                            HrContractQueryVo queryVo) {
        List<Long> subtreeIds = queryVo == null || queryVo.getDeptId() == null
                ? List.of()
                : sysDeptService.findSubtreeIds(queryVo.getDeptId());
        return Result.ok(hrContractService.page(
                PageWindow.of(page, limit), queryVo, subtreeIds, scope()));
    }

    @BackofficeCheck("/business/hr/contract")
    @Operation(summary = "劳动合同详情")
    @GetMapping("get/{id}")
    public Result get(@PathVariable Long id) {
        return Result.ok(hrContractService.detail(id, scope()));
    }

    /** 按员工读：同档范围，范围外员工返回空列表（不泄露存在性）。 */
    @BackofficeCheck("/business/hr/contract")
    @Operation(summary = "某员工的劳动合同（只读）")
    @GetMapping("by-employee/{employeeId}")
    public Result byEmployee(@PathVariable Long employeeId) {
        return Result.ok(hrContractService.byEmployee(employeeId, scope()));
    }

    /** 合同页部门筛选树：只判本页授予，不借道员工档案页（#513）。 */
    @BackofficeCheck("/business/hr/contract")
    @Operation(summary = "合同页部门树（只读，只含启用部门）")
    @GetMapping("depts")
    public Result depts() {
        return Result.ok(hrEmployeeService.enabledDeptTree());
    }

    /** 新增合同时的员工候选：只判本页授予，不要求员工档案页。 */
    @BackofficeCheck("/business/hr/contract")
    @Operation(summary = "合同页员工候选（只读，只含未删除档案）")
    @GetMapping("employees")
    public Result employees() {
        return Result.ok(hrContractService.employeeOptions(scope()));
    }

    @BackofficeCheck(value = "/business/hr/contract", permission = "hr:contract:add")
    @Operation(summary = "新增劳动合同")
    @OperLog(title = "人事·新增劳动合同", businessType = BusinessType.CREATE)
    @PostMapping("save")
    public Result save(@Valid @RequestBody HrContractSaveRequest request) {
        hrContractService.saveContract(request, scope());
        return Result.ok();
    }

    @BackofficeCheck(value = "/business/hr/contract", permission = "hr:contract:renew")
    @Operation(summary = "续签劳动合同（旧置已续签 + 新置生效，不写异动）")
    @OperLog(title = "人事·续签劳动合同", businessType = BusinessType.UPDATE)
    @PostMapping("{id}/renew")
    public Result renew(@PathVariable Long id, @Valid @RequestBody HrContractRenewRequest request) {
        hrContractService.renew(id, request, scope());
        return Result.ok();
    }

    @BackofficeCheck(value = "/business/hr/contract", permission = "hr:contract:terminate")
    @Operation(summary = "提前终止劳动合同（仅生效合同）")
    @OperLog(title = "人事·终止劳动合同", businessType = BusinessType.UPDATE)
    @PostMapping("{id}/terminate")
    public Result terminate(@PathVariable Long id) {
        hrContractService.terminate(id, scope());
        return Result.ok();
    }

    private DataScope scope() {
        return dataScopeProvider.resolve(LoginUserInfoHelper.getUserId());
    }
}
