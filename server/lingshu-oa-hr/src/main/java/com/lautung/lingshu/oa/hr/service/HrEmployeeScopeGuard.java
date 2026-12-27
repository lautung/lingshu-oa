package com.lautung.lingshu.oa.hr.service;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.repository.HrEmployeeRepository;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.model.hr.HrEmployeeContract;
import com.lautung.lingshu.oa.model.system.DataScope;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 员工档案的范围门（#377/#378/#379，ADR 0053/0071）：档案读写与单据发起前都要先按五档数据范围
 * 读回目标档案，范围外与不存在同文案，不泄露存在性。
 *
 * <p>这是本模块里这条规则的唯一落点：员工、合同、调岗单、离职单四处调用方不再各写一份。
 */
@Component
public class HrEmployeeScopeGuard {

    private final HrEmployeeRepository employeeRepository;

    public HrEmployeeScopeGuard(HrEmployeeRepository employeeRepository) {
        this.employeeRepository = employeeRepository;
    }

    /**
     * 读回档案并核对数据范围；不存在或落在范围外一律 201「员工档案不存在」。
     *
     * <p>用带范围的详情查询做范围判定（不是先查再比），与列表/详情同一条 SQL 口径。
     */
    public HrEmployee require(Long employeeId, DataScope scope) {
        HrEmployee employee = employeeId == null ? null : employeeRepository.getById(employeeId);
        LocalDate today = LocalDate.now();
        if (employee == null || employeeRepository.findScopedDetail(employeeId, scope, today,
                today.plusDays(HrEmployeeContract.EXPIRING_DAYS)) == null) {
            throw new BusinessException(201, "员工档案不存在");
        }
        return employee;
    }

    /**
     * 已锁定档案的当前数据范围判定：部门列 = 档案当前 {@code dept_id}，本人列 = 档案当前
     * {@code user_id}，与 XML {@code scopeFilter} 同口径。提交事务锁员工行后用它复核当前范围，
     * 避免单据上的旧部门/账号快照被用来越权提交（#496）。
     */
    public boolean visible(HrEmployee employee, DataScope scope) {
        if (employee == null || scope == null) {
            return false;
        }
        if (scope.isUnrestricted()) {
            return true;
        }
        boolean inDept = employee.getDeptId() != null
                && scope.getDeptIds().contains(employee.getDeptId());
        boolean isSelf = employee.getUserId() != null
                && scope.getSelfUserId() != null
                && scope.getSelfUserId().equals(employee.getUserId());
        return inDept || isSelf;
    }
}
