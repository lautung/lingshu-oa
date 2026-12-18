package com.lautung.lingshu.oa.hr.application;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.repository.HrEmployeeRepository;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;

/**
 * 人事单据写请求与适配器共用的纯辅助函数（#379）：文本规范化、审批发起人回查与在职档案校验。
 */
public final class HrApplyTexts {

    private HrApplyTexts() {
    }

    /** 去首尾空白；空白串折叠为 {@code null}（原因/交接说明等可空字段的统一口径）。 */
    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 发起人（人事操作员）从审批行回查；没有审批行时退回 0（异动行只在通过时写）。 */
    public static Long operatorOf(BusinessApprovalReader approvalReader,
                                  String businessType, Long businessId) {
        Long operator = approvalReader.latestSubmissionUserId(businessType, businessId);
        return operator == null ? 0L : operator;
    }

    /** 读取在职员工档案（提交前校验用）；不存在或已离职按命名 201 拒绝。 */
    public static HrEmployee requireActiveEmployee(HrEmployeeRepository employeeRepository,
                                                   Long employeeId, String rejectMessage) {
        return assertActive(employeeId == null ? null : employeeRepository.getById(employeeId),
                rejectMessage);
    }

    /** 行锁读在职员工档案（终态回写用，防离职先通过后调岗仍篡改档案）。 */
    public static HrEmployee lockActiveEmployee(HrEmployeeRepository employeeRepository,
                                                Long employeeId, String rejectMessage) {
        return assertActive(
                employeeId == null ? null : employeeRepository.findByIdForUpdate(employeeId),
                rejectMessage);
    }

    private static HrEmployee assertActive(HrEmployee employee, String rejectMessage) {
        if (employee == null) {
            throw new BusinessException(201, "员工档案不存在");
        }
        if (employee.getStatus() == null || employee.getStatus() != HrEmployee.STATUS_ACTIVE) {
            throw new BusinessException(201, rejectMessage);
        }
        return employee;
    }
}
