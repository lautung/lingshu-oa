package com.lautung.lingshu.oa.hr.controller;

import com.lautung.lingshu.oa.auth.service.SysDeptService;
import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.hr.service.HrEmployeeService;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeRehireRequest;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeSaveRequest;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeUpdateRequest;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 员工档案（#377，ADR 0071）：读写都判页面 {@code /business/hr/employee}；写动作分别挂
 * {@code hr:employee:add|edit|remove|rehire} 按钮点并记操作日志（ADR 0054）。
 *
 * <p>读端点只判页面授予、不借道 {@code sysUser}/{@code sysDept}/{@code sysPost}：
 * 人事管理员可能没有那些配置页的授予。列表/详情/编辑/删除/再入职都套五档数据范围
 * （部门列 {@code hr_employee.dept_id} + 本人列 {@code hr_employee.user_id}），
 * 范围外的 ID 一律 201「员工档案不存在」。
 */
@Tag(name = "员工档案接口")
@RestController
@RequestMapping("/admin/hr/employee")
public class HrEmployeeController {

    @Autowired
    private HrEmployeeService hrEmployeeService;

    @Autowired
    private SysDeptService sysDeptService;

    @Autowired
    private SysPostService sysPostService;

    @Autowired
    private DataScopeProvider dataScopeProvider;

    @BackofficeCheck("/business/hr/employee")
    @Operation(summary = "员工档案分页查询")
    @GetMapping("{page}/{limit}")
    public Result pageQuery(@PathVariable Long page,
                            @PathVariable Long limit,
                            HrEmployeeQueryVo queryVo) {
        List<Long> subtreeIds = queryVo == null || queryVo.getDeptId() == null
                ? List.of()
                : sysDeptService.findSubtreeIds(queryVo.getDeptId());
        return Result.ok(hrEmployeeService.page(
                PageWindow.of(page, limit), queryVo, subtreeIds, scope()));
    }

    @BackofficeCheck("/business/hr/employee")
    @Operation(summary = "员工档案详情")
    @GetMapping("get/{id}")
    public Result get(@PathVariable Long id) {
        return Result.ok(hrEmployeeService.detail(id, scope()));
    }

    @BackofficeCheck("/business/hr/employee")
    @Operation(summary = "员工统计卡（在职/待入职/合同提醒占位）")
    @GetMapping("stats")
    public Result stats() {
        return Result.ok(hrEmployeeService.stats(scope()));
    }

    /** 可绑定账号：只列启用且未被其他档案占用的账号；编辑时把自己当前的绑定留在候选里。 */
    @BackofficeCheck("/business/hr/employee")
    @Operation(summary = "可绑定账号选项（只读）")
    @GetMapping("accounts")
    public Result accounts(@RequestParam(required = false) Long employeeId) {
        return Result.ok(hrEmployeeService.bindableAccounts(employeeId));
    }

    /** 启用部门树：只判本页授予，不要求部门管理页。 */
    @BackofficeCheck("/business/hr/employee")
    @Operation(summary = "员工页部门树（只读，只含启用部门）")
    @GetMapping("depts")
    public Result depts() {
        List<SysDept> tree = enabledDepts(sysDeptService.findTree());
        return Result.ok(tree);
    }

    /** 启用岗位列表：只判本页授予，不要求岗位管理页。 */
    @BackofficeCheck("/business/hr/employee")
    @Operation(summary = "员工页岗位选项（只读，只含启用岗位）")
    @GetMapping("posts")
    public Result posts() {
        List<SysPost> posts = sysPostService.findEnabledOptions();
        return Result.ok(posts);
    }

    /** 直属上级候选：只列在职档案，排除自身（仅展示，不参与审批人解析）。 */
    @BackofficeCheck("/business/hr/employee")
    @Operation(summary = "直属上级选项（只读，只含在职档案）")
    @GetMapping("leaders")
    public Result leaders(@RequestParam(required = false) Long excludeId) {
        return Result.ok(hrEmployeeService.leaderOptions(excludeId));
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:add")
    @Operation(summary = "新建员工档案")
    @OperLog(title = "人事·新建员工档案", businessType = BusinessType.CREATE)
    @PostMapping("save")
    public Result save(@Valid @RequestBody HrEmployeeSaveRequest request) {
        hrEmployeeService.saveEmployee(request, LoginUserInfoHelper.getUserId());
        return Result.ok();
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:edit")
    @Operation(summary = "修改员工档案（工号只读，组织变更镜像到账号）")
    @OperLog(title = "人事·修改员工档案", businessType = BusinessType.UPDATE)
    @PutMapping("update")
    public Result update(@Valid @RequestBody HrEmployeeUpdateRequest request) {
        hrEmployeeService.updateEmployee(request, LoginUserInfoHelper.getUserId(), scope());
        return Result.ok();
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:rehire")
    @Operation(summary = "再入职（仅离职档案；不自动启用账号）")
    @OperLog(title = "人事·员工再入职", businessType = BusinessType.UPDATE)
    @PostMapping("{id}/rehire")
    public Result rehire(@PathVariable Long id, @Valid @RequestBody HrEmployeeRehireRequest request) {
        hrEmployeeService.rehire(id, request, LoginUserInfoHelper.getUserId(), scope());
        return Result.ok();
    }

    @BackofficeCheck(value = "/business/hr/employee", permission = "hr:employee:remove")
    @Operation(summary = "删除员工档案（仅录入错误：无账号/合同/单据）")
    @OperLog(title = "人事·删除员工档案", businessType = BusinessType.DELETE)
    @DeleteMapping("remove/{id}")
    public Result remove(@PathVariable Long id) {
        hrEmployeeService.removeEmployee(id, scope());
        return Result.ok();
    }

    private DataScope scope() {
        return dataScopeProvider.resolve(LoginUserInfoHelper.getUserId());
    }

    /** 部门树去掉停用部门（连同其下级一并去掉），表单只可选启用部门。 */
    private List<SysDept> enabledDepts(List<SysDept> nodes) {
        if (nodes == null) {
            return List.of();
        }
        return nodes.stream()
                .filter(node -> node.getStatus() != null && node.getStatus() == 1)
                .peek(node -> node.setChildren(enabledDepts(node.getChildren())))
                .toList();
    }
}
