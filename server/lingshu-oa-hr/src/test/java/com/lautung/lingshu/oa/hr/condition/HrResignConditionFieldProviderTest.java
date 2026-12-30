package com.lautung.lingshu.oa.hr.condition;

import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.repository.HrResignRepository;
import com.lautung.lingshu.oa.model.hr.HrBusinessTypes;
import com.lautung.lingshu.oa.model.hr.HrResign;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionOperator;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 离职条件字段提供方（#595）：提交人与员工所属部门分开，字段只信服务端离职单。 */
class HrResignConditionFieldProviderTest {

    private static final long OPERATOR_ID = 1L;
    private static final long OPERATOR_DEPT_ID = 100L;
    private static final long RESIGN_ID = 7L;
    private static final long EMPLOYEE_ID = 11L;
    private static final long EMPLOYEE_DEPT_ID = 201L;

    private final HrResignRepository resignRepository = mock(HrResignRepository.class);
    private final SysUserService userService = mock(SysUserService.class);
    private final HrResignConditionFieldProvider provider = new HrResignConditionFieldProvider(
            resignRepository, userService);

    @Test
    void declaresApplicantAndEmployeeDeptAndLeaveDateFields() {
        assertEquals(HrBusinessTypes.RESIGN, provider.businessType());

        List<ConditionFieldDefinition> fields = provider.fields();
        assertEquals(List.of("applicantId", "applicantDeptId", "employeeDeptId", "leaveDate"),
                fields.stream().map(ConditionFieldDefinition::field).toList());
        assertEquals("申请人", fields.get(0).label());
        assertEquals(ConditionFieldType.USER, fields.get(0).type());
        assertEquals("申请部门", fields.get(1).label());
        assertEquals(ConditionFieldType.DEPT, fields.get(1).type());
        assertEquals("所属部门", fields.get(2).label());
        assertEquals(ConditionFieldType.DEPT, fields.get(2).type());
        assertEquals(List.of(ConditionOperator.IN, ConditionOperator.NOT_IN), fields.get(2).operators());
        assertEquals("离职日期", fields.get(3).label());
        assertEquals(ConditionFieldType.DATE, fields.get(3).type());
        assertEquals(List.of(ConditionOperator.BEFORE, ConditionOperator.AFTER,
                ConditionOperator.BETWEEN), fields.get(3).operators());
    }

    @Test
    void readsEmployeeDeptAndLeaveDateFromResignDocumentNotFormValues() {
        LocalDate leaveDate = LocalDate.of(2027, 3, 31);
        when(resignRepository.getById(RESIGN_ID)).thenReturn(resign(EMPLOYEE_ID, EMPLOYEE_DEPT_ID,
                leaveDate));
        SysUser operator = new SysUser();
        operator.setId(OPERATOR_ID);
        operator.setDeptId(OPERATOR_DEPT_ID);
        when(userService.getById(OPERATOR_ID)).thenReturn(operator);

        Map<String, Object> values = provider.values(new BusinessConditionContext(
                OPERATOR_ID, HrBusinessTypes.RESIGN, RESIGN_ID,
                "{\"formData\":{\"employeeDeptId\":\"999\",\"leaveDate\":\"2099-01-01\"}}"));

        assertEquals(String.valueOf(OPERATOR_ID), values.get("applicantId"));
        assertEquals(String.valueOf(OPERATOR_DEPT_ID), values.get("applicantDeptId"));
        assertEquals(String.valueOf(EMPLOYEE_DEPT_ID), values.get("employeeDeptId"));
        assertEquals(leaveDate, values.get("leaveDate"));
    }

    @Test
    void missingOperatorDepartmentIsNotAMappingFailure() {
        when(resignRepository.getById(RESIGN_ID)).thenReturn(resign(EMPLOYEE_ID, EMPLOYEE_DEPT_ID,
                LocalDate.of(2027, 3, 31)));
        when(userService.getById(OPERATOR_ID)).thenReturn(null);

        Map<String, Object> values = provider.values(new BusinessConditionContext(
                OPERATOR_ID, HrBusinessTypes.RESIGN, RESIGN_ID, null));

        assertNull(values.get("applicantDeptId"));
        assertEquals(String.valueOf(EMPLOYEE_DEPT_ID), values.get("employeeDeptId"));
    }

    @Test
    void missingOrIncompleteResignDocumentBlocksMappingExplicitly() {
        assertMappingFailure(null, "条件字段映射失败：缺少离职单标识");
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.RESIGN, null, null), "条件字段映射失败：缺少离职单标识");

        when(resignRepository.getById(99L)).thenReturn(null);
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.RESIGN, 99L, null), "条件字段映射失败：离职单不存在");

        when(resignRepository.getById(8L)).thenReturn(resign(null, EMPLOYEE_DEPT_ID,
                LocalDate.of(2027, 3, 31)));
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.RESIGN, 8L, null), "条件字段映射失败：员工缺失");

        when(resignRepository.getById(9L)).thenReturn(resign(EMPLOYEE_ID, null,
                LocalDate.of(2027, 3, 31)));
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.RESIGN, 9L, null), "条件字段映射失败：所属部门缺失");

        when(resignRepository.getById(10L)).thenReturn(resign(EMPLOYEE_ID, EMPLOYEE_DEPT_ID, null));
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.RESIGN, 10L, null), "条件字段映射失败：离职日期缺失");
    }

    private void assertMappingFailure(BusinessConditionContext context, String expectedMessage) {
        BusinessException failure = assertThrows(BusinessException.class,
                () -> provider.values(context));
        assertEquals(201, failure.getCode());
        assertEquals(expectedMessage, failure.getMessage());
    }

    private static HrResign resign(Long employeeId, Long deptId, LocalDate leaveDate) {
        HrResign resign = new HrResign();
        resign.setId(RESIGN_ID);
        resign.setEmployeeId(employeeId);
        resign.setDeptId(deptId);
        resign.setLeaveDate(leaveDate);
        return resign;
    }
}
