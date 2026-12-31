package com.lautung.lingshu.oa.hr.condition;

import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.repository.HrTransferRepository;
import com.lautung.lingshu.oa.model.hr.HrBusinessTypes;
import com.lautung.lingshu.oa.model.hr.HrTransfer;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 调岗条件字段提供方（#595）：提交人与员工分开，字段只信服务端调岗单。 */
class HrTransferConditionFieldProviderTest {

    private static final long OPERATOR_ID = 1L;
    private static final long OPERATOR_DEPT_ID = 100L;
    private static final long TRANSFER_ID = 7L;
    private static final long EMPLOYEE_ID = 11L;
    private static final long OLD_DEPT_ID = 201L;
    private static final long NEW_DEPT_ID = 202L;
    private static final long NEW_POST_ID = 301L;

    private final HrTransferRepository transferRepository = mock(HrTransferRepository.class);
    private final SysPostService postService = mock(SysPostService.class);
    private final SysUserService userService = mock(SysUserService.class);
    private final HrTransferConditionFieldProvider provider = new HrTransferConditionFieldProvider(
            transferRepository, postService, userService);

    @BeforeEach
    void stubPosts() {
        when(postService.list()).thenReturn(List.of(
                post(302L, "高级专员", 2), post(NEW_POST_ID, "经理", 1)));
    }

    @Test
    void declaresApplicantAndEmployeeTransferFieldsWithPostOptions() {
        assertEquals(HrBusinessTypes.TRANSFER, provider.businessType());

        List<ConditionFieldDefinition> fields = provider.fields();
        assertEquals(List.of("applicantId", "applicantDeptId", "employeeDeptId", "newDeptId",
                        "newPostId", "effectiveDate"),
                fields.stream().map(ConditionFieldDefinition::field).toList());
        assertEquals("申请人", fields.get(0).label());
        assertEquals(ConditionFieldType.USER, fields.get(0).type());
        assertEquals(List.of(ConditionOperator.IN, ConditionOperator.NOT_IN), fields.get(0).operators());
        assertEquals("申请部门", fields.get(1).label());
        assertEquals(ConditionFieldType.DEPT, fields.get(1).type());
        assertEquals("员工原部门", fields.get(2).label());
        assertEquals(ConditionFieldType.DEPT, fields.get(2).type());
        assertEquals(List.of(ConditionOperator.IN, ConditionOperator.NOT_IN), fields.get(2).operators());
        assertEquals("目标部门", fields.get(3).label());
        assertEquals(ConditionFieldType.DEPT, fields.get(3).type());
        assertEquals("目标岗位", fields.get(4).label());
        assertEquals(ConditionFieldType.OPTION, fields.get(4).type());
        assertEquals(List.of(ConditionOperator.EQ, ConditionOperator.NE, ConditionOperator.ONE_OF),
                fields.get(4).operators());
        assertEquals(List.of(
                new ConditionFieldDefinition.Option("经理", String.valueOf(NEW_POST_ID)),
                new ConditionFieldDefinition.Option("高级专员", "302")), fields.get(4).options());
        assertEquals("生效日期", fields.get(5).label());
        assertEquals(ConditionFieldType.DATE, fields.get(5).type());
        assertEquals(List.of(ConditionOperator.BEFORE, ConditionOperator.AFTER,
                ConditionOperator.BETWEEN), fields.get(5).operators());
    }

    @Test
    void readsEmployeeAndTargetOrganizationFromTransferDocumentNotFormValues() {
        LocalDate effectiveDate = LocalDate.of(2027, 2, 1);
        when(transferRepository.getById(TRANSFER_ID)).thenReturn(transfer(EMPLOYEE_ID, OLD_DEPT_ID,
                NEW_DEPT_ID, NEW_POST_ID, effectiveDate));
        SysUser operator = new SysUser();
        operator.setId(OPERATOR_ID);
        operator.setDeptId(OPERATOR_DEPT_ID);
        when(userService.getById(OPERATOR_ID)).thenReturn(operator);

        Map<String, Object> values = provider.values(new BusinessConditionContext(
                OPERATOR_ID, HrBusinessTypes.TRANSFER, TRANSFER_ID,
                "{\"formData\":{\"employeeDeptId\":\"999\",\"newDeptId\":\"999\"}}"));

        assertEquals(String.valueOf(OPERATOR_ID), values.get("applicantId"));
        assertEquals(String.valueOf(OPERATOR_DEPT_ID), values.get("applicantDeptId"));
        assertEquals(String.valueOf(OLD_DEPT_ID), values.get("employeeDeptId"));
        assertEquals(String.valueOf(NEW_DEPT_ID), values.get("newDeptId"));
        assertEquals(String.valueOf(NEW_POST_ID), values.get("newPostId"));
        assertEquals(effectiveDate, values.get("effectiveDate"));
    }

    @Test
    void missingOperatorDepartmentIsNotAMappingFailure() {
        when(transferRepository.getById(TRANSFER_ID)).thenReturn(transfer(EMPLOYEE_ID, OLD_DEPT_ID,
                NEW_DEPT_ID, NEW_POST_ID, LocalDate.of(2027, 2, 1)));
        when(userService.getById(OPERATOR_ID)).thenReturn(null);

        Map<String, Object> values = provider.values(new BusinessConditionContext(
                OPERATOR_ID, HrBusinessTypes.TRANSFER, TRANSFER_ID, null));

        assertNull(values.get("applicantDeptId"));
        assertEquals(String.valueOf(OLD_DEPT_ID), values.get("employeeDeptId"));
    }

    @Test
    void missingOrIncompleteTransferDocumentBlocksMappingExplicitly() {
        assertMappingFailure(null, "条件字段映射失败：缺少调岗单标识");
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.TRANSFER, null, null), "条件字段映射失败：缺少调岗单标识");

        when(transferRepository.getById(99L)).thenReturn(null);
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.TRANSFER, 99L, null), "条件字段映射失败：调岗单不存在");

        when(transferRepository.getById(8L)).thenReturn(transfer(null, OLD_DEPT_ID, NEW_DEPT_ID,
                NEW_POST_ID, LocalDate.of(2027, 2, 1)));
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.TRANSFER, 8L, null), "条件字段映射失败：员工缺失");

        when(transferRepository.getById(9L)).thenReturn(transfer(EMPLOYEE_ID, null, NEW_DEPT_ID,
                NEW_POST_ID, LocalDate.of(2027, 2, 1)));
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.TRANSFER, 9L, null), "条件字段映射失败：员工原部门缺失");

        when(transferRepository.getById(10L)).thenReturn(transfer(EMPLOYEE_ID, OLD_DEPT_ID, null,
                NEW_POST_ID, LocalDate.of(2027, 2, 1)));
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.TRANSFER, 10L, null), "条件字段映射失败：目标部门缺失");

        when(transferRepository.getById(11L)).thenReturn(transfer(EMPLOYEE_ID, OLD_DEPT_ID,
                NEW_DEPT_ID, null, LocalDate.of(2027, 2, 1)));
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.TRANSFER, 11L, null), "条件字段映射失败：目标岗位缺失");

        when(transferRepository.getById(12L)).thenReturn(transfer(EMPLOYEE_ID, OLD_DEPT_ID,
                NEW_DEPT_ID, NEW_POST_ID, null));
        assertMappingFailure(new BusinessConditionContext(OPERATOR_ID,
                HrBusinessTypes.TRANSFER, 12L, null), "条件字段映射失败：生效日期缺失");
    }

    private void assertMappingFailure(BusinessConditionContext context, String expectedMessage) {
        BusinessException failure = assertThrows(BusinessException.class,
                () -> provider.values(context));
        assertEquals(201, failure.getCode());
        assertEquals(expectedMessage, failure.getMessage());
    }

    private static SysPost post(Long id, String name, int sortValue) {
        SysPost post = new SysPost();
        post.setId(id);
        post.setName(name);
        post.setSortValue(sortValue);
        return post;
    }

    private static HrTransfer transfer(Long employeeId, Long deptId, Long newDeptId, Long newPostId,
                                       LocalDate effectiveDate) {
        HrTransfer transfer = new HrTransfer();
        transfer.setId(TRANSFER_ID);
        transfer.setEmployeeId(employeeId);
        transfer.setDeptId(deptId);
        transfer.setNewDeptId(newDeptId);
        transfer.setNewPostId(newPostId);
        transfer.setEffectiveDate(effectiveDate);
        return transfer;
    }
}
