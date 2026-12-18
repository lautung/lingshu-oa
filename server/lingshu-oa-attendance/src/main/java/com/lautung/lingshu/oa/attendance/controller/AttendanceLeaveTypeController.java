package com.lautung.lingshu.oa.attendance.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.attendance.service.AttendanceLeaveTypeService;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveType;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeSaveRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeUpdateRequest;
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

import java.util.List;

/**
 * 假期类型管理（#280，ADR 0073）：配置数据不套数据范围（ADR 0052）；
 * 读写都判 {@code /business/attendance/leave} 页面授予，写动作分别挂
 * attendance:type:add|edit|remove 按钮点并记操作日志（ADR 0054）。
 *
 * <p>类型被流水/请假单引用后删除返回 201「假期类型已被引用，只能停用」；
 * 停用走修改端点（status=0），历史流水照读。
 */
@Tag(name = "假期类型接口")
@RestController
@RequestMapping("/admin/attendance/leave-type")
public class AttendanceLeaveTypeController {

    @Autowired
    private AttendanceLeaveTypeService attendanceLeaveTypeService;

    @BackofficeCheck("/business/attendance/leave")
    @Operation(summary = "假期类型分页查询")
    @GetMapping("{page}/{limit}")
    public Result pageQuery(@PathVariable Long page,
                            @PathVariable Long limit,
                            AttendanceLeaveTypeQueryVo queryVo) {
        Page<AttendanceLeaveType> pageParam = PageWindow.of(page, limit);
        IPage<AttendanceLeaveType> pageModel = attendanceLeaveTypeService.page(pageParam, queryVo);
        return Result.ok(pageModel);
    }

    @BackofficeCheck("/business/attendance/leave")
    @Operation(summary = "假期类型选项（发放/筛选下拉；停用类型也返回）")
    @GetMapping("options")
    public Result options() {
        List<AttendanceLeaveType> options = attendanceLeaveTypeService.options();
        return Result.ok(options);
    }

    @BackofficeCheck(value = "/business/attendance/leave", permission = "attendance:type:add")
    @Operation(summary = "新增假期类型")
    @OperLog(title = "考勤·新增假期类型", businessType = BusinessType.CREATE)
    @PostMapping("save")
    public Result save(@Valid @RequestBody AttendanceLeaveTypeSaveRequest request) {
        attendanceLeaveTypeService.saveType(request);
        return Result.ok();
    }

    @BackofficeCheck(value = "/business/attendance/leave", permission = "attendance:type:edit")
    @Operation(summary = "修改假期类型（完整表单覆盖，含启停用）")
    @OperLog(title = "考勤·修改假期类型", businessType = BusinessType.UPDATE)
    @PutMapping("update")
    public Result update(@Valid @RequestBody AttendanceLeaveTypeUpdateRequest request) {
        attendanceLeaveTypeService.updateType(request);
        return Result.ok();
    }

    @BackofficeCheck(value = "/business/attendance/leave", permission = "attendance:type:remove")
    @Operation(summary = "删除假期类型（有引用历史时只能停用）")
    @OperLog(title = "考勤·删除假期类型", businessType = BusinessType.DELETE)
    @DeleteMapping("remove/{id}")
    public Result remove(@PathVariable Long id) {
        attendanceLeaveTypeService.removeType(id);
        return Result.ok();
    }
}
