package com.lautung.lingshu.oa.hr.controller;

import com.lautung.lingshu.oa.auth.service.SysDeptService;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.hr.service.HrChangeService;
import com.lautung.lingshu.oa.hr.service.HrEmployeeService;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.hr.HrChangeQueryVo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 人事异动台账（#379，ADR 0071 §异动）：只读分页，无按钮点（异动页只读）。
 *
 * <p>读判页面 {@code /business/hr/change}；五档数据范围落
 * {@code hr_employee_change.dept_id}（生效后部门快照）与 {@code user_id}（员工账号快照）。
 */
@Tag(name = "人事异动接口")
@RestController
@RequestMapping("/admin/hr/change")
public class HrChangeController {

    @Autowired
    private HrChangeService hrChangeService;

    @Autowired
    private HrEmployeeService hrEmployeeService;

    @Autowired
    private SysDeptService sysDeptService;

    @Autowired
    private DataScopeProvider dataScopeProvider;

    @BackofficeCheck("/business/hr/change")
    @Operation(summary = "人事异动台账分页查询（只读）")
    @GetMapping("{page}/{limit}")
    public Result pageQuery(@PathVariable Long page,
                            @PathVariable Long limit,
                            HrChangeQueryVo queryVo) {
        List<Long> subtreeIds = queryVo == null || queryVo.getDeptId() == null
                ? List.of()
                : sysDeptService.findSubtreeIds(queryVo.getDeptId());
        return Result.ok(hrChangeService.page(
                PageWindow.of(page, limit), queryVo, subtreeIds, scope()));
    }

    /** 异动台账部门筛选树：只判本页授予，不借道员工档案页（#513）。 */
    @BackofficeCheck("/business/hr/change")
    @Operation(summary = "异动页部门树（只读，只含启用部门）")
    @GetMapping("depts")
    public Result depts() {
        return Result.ok(hrEmployeeService.enabledDeptTree());
    }

    private DataScope scope() {
        return dataScopeProvider.resolve(LoginUserInfoHelper.getUserId());
    }
}
