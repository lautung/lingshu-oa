package com.lautung.lingshu.oa.auth.controller;

import com.lautung.lingshu.oa.auth.datascope.DataScopeResolver;
import com.lautung.lingshu.oa.auth.service.SysRoleService;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.system.AssignRoleUsersVo;
import com.lautung.lingshu.oa.vo.system.AssginRoleVo;
import com.lautung.lingshu.oa.vo.system.SysDeptOptionVo;
import com.lautung.lingshu.oa.vo.system.SysRoleDetailVo;
import com.lautung.lingshu.oa.vo.system.SysRoleQueryVo;
import com.lautung.lingshu.oa.vo.system.SysRoleSaveRequest;
import com.lautung.lingshu.oa.vo.system.SysRoleUpdateRequest;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Tag(name = "角色管理接口")
@RestController
@RequestMapping("/admin/system/sysRole")
public class SysRoleController {

    // http://localhost:8800/admin/system/sysRole/findAll

    //注入service
    @Autowired
    private SysRoleService sysRoleService;

    @Autowired
    private DataScopeResolver dataScopeResolver;

    //1 查询所有角色 和 当前用户所属角色
    @BackofficeCheck("/system/sysUser")
    @Operation(summary = "获取角色")
    @GetMapping("/toAssign/{userId}")
    public Result toAssign(@PathVariable Long userId) {
        DataScope scope = dataScopeResolver.resolve(LoginUserInfoHelper.getUserId());
        Map<String,Object> map = sysRoleService.findRoleDataByUserId(userId, scope);
        return Result.ok(map);
    }

    //2 为用户分配角色
    @BackofficeCheck(value = "/system/sysUser", permission = "system:user:assignRole")
    @Operation(summary = "为用户分配角色")
    @OperLog(title = "用户管理·分配角色", businessType = BusinessType.ASSIGN)
    @PostMapping("/doAssign")
    public Result doAssign(@Valid @RequestBody AssginRoleVo assginRoleVo) {
        DataScope scope = dataScopeResolver.resolve(LoginUserInfoHelper.getUserId());
        sysRoleService.doAssign(assginRoleVo, scope);
        return Result.ok();
    }

    /**
     * 角色侧成员分页（#256）：与用户侧写同一张 {@code sys_user_role}，读取不套数据范围。
     * {@code assigned} 为 true 只返回成员、false 只返回非成员，缺省不过滤。
     */
    @BackofficeCheck("/system/sysRole")
    @Operation(summary = "分页查询角色成员")
    @GetMapping("{id}/users")
    public Result roleUsers(@PathVariable Long id,
                            @RequestParam(required = false) String keyword,
                            @RequestParam(required = false) Boolean assigned,
                            @RequestParam(defaultValue = "1") Long page,
                            @RequestParam(defaultValue = "10") Long limit) {
        return Result.ok(sysRoleService.findRoleUsers(id, keyword, assigned, page, limit));
    }

    /** 角色侧整体替换成员集合（#256）：空列表清空，写动作挂「角色·分配用户」。 */
    @BackofficeCheck(value = "/system/sysRole", permission = "system:role:assignUser")
    @Operation(summary = "为角色分配用户")
    @OperLog(title = "角色·分配用户", businessType = BusinessType.ASSIGN)
    @PostMapping("/doAssignUsers")
    public Result doAssignUsers(@Valid @RequestBody AssignRoleUsersVo assignRoleUsersVo) {
        sysRoleService.assignUsers(assignRoleUsersVo.getRoleId(), assignRoleUsersVo.getUserIds());
        return Result.ok();
    }

    //统一返回数据结果
    @BackofficeCheck("/system/sysRole")
    @Operation(summary = "查询所有角色")
    @GetMapping("/findAll")
    public Result findAll() {
        //调用service的方法
        List<SysRole> list = sysRoleService.list();
        return Result.ok(list);
    }

    //条件分页查询
    //page 当前页  limit 每页显示记录数
    //SysRoleQueryVo 条件对象
    @BackofficeCheck("/system/sysRole")
    @Operation(summary = "条件分页查询")
    @GetMapping("{page}/{limit}")
    public Result pageQueryRole(@PathVariable Long page,
                                @PathVariable Long limit,
                                SysRoleQueryVo sysRoleQueryVo) {
        //调用service的方法实现
        //1 创建Page对象，传递分页相关参数
        //page 当前页  limit 每页显示记录数
        Page<SysRole> pageParam = PageWindow.of(page, limit);

        //2 调用语义分页方法（角色名筛选在 Repository 组装）
        IPage<SysRole> pageModel = sysRoleService.findRolePage(pageParam, sysRoleQueryVo.getRoleName());
        return Result.ok(pageModel);
    }

    //添加角色
    @BackofficeCheck(value = "/system/sysRole", permission = "system:role:add")
    @Operation(summary = "添加角色")
    @OperLog(title = "角色管理·新增角色", businessType = BusinessType.CREATE)
    @PostMapping ("save")
    public Result save(@Valid @RequestBody SysRoleSaveRequest request) {
        sysRoleService.saveRole(request.toEntity(), request.getDeptIds());
        return Result.ok();
    }

    //修改角色-根据id查询
    @BackofficeCheck("/system/sysRole")
    @Operation(summary = "根据id查询")
    @GetMapping("get/{id}")
    public Result get(@PathVariable Long id) {
        SysRoleDetailVo detail = sysRoleService.findDetail(id);
        return Result.ok(detail);
    }

    /** 数据范围「自定部门」的只读选项；部门 CRUD 不在本票内，不提供写端点。 */
    @BackofficeCheck("/system/sysRole")
    @Operation(summary = "查询部门选项")
    @GetMapping("depts")
    public Result depts() {
        List<SysDeptOptionVo> options = sysRoleService.findDeptOptions();
        return Result.ok(options);
    }

    //修改角色-最终修改
    @BackofficeCheck(value = "/system/sysRole", permission = "system:role:edit")
    @Operation(summary = "修改角色")
    @OperLog(title = "角色管理·修改角色", businessType = BusinessType.UPDATE)
    @PutMapping ("update")
    public Result update(@Valid @RequestBody SysRoleUpdateRequest request) {
        sysRoleService.updateRole(request.toEntity(), request.getDeptIds());
        return Result.ok();
    }

    //根据id删除
    @BackofficeCheck(value = "/system/sysRole", permission = "system:role:remove")
    @Operation(summary = "根据id删除")
    @OperLog(title = "角色管理·删除角色", businessType = BusinessType.DELETE)
    @DeleteMapping("remove/{id}")
    public Result remove(@PathVariable Long id) {
        boolean is_success = sysRoleService.removeById(id);
        if(is_success) {
            return Result.ok();
        } else {
            return Result.fail();
        }
    }

    //批量删除
    // 前端数组 [1,2,3]
    @BackofficeCheck(value = "/system/sysRole", permission = "system:role:remove")
    @Operation(summary = "批量删除")
    @OperLog(title = "角色管理·批量删除角色", businessType = BusinessType.DELETE)
    @DeleteMapping("batchRemove")
    public Result batchRemove(@RequestBody List<Long> idList) {
        boolean is_success = sysRoleService.removeByIds(idList);
        if(is_success) {
            return Result.ok();
        } else {
            return Result.fail();
        }
    }
}
