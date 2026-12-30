package com.lautung.lingshu.oa.hr.condition;

import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.repository.HrResignRepository;
import com.lautung.lingshu.oa.model.hr.HrBusinessTypes;
import com.lautung.lingshu.oa.model.hr.HrResign;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldProvider;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 离职单条件字段提供方（#595，ADR 0091/0094）：人事代办离职时，提交人与涉及员工分开表示，
 * 并在发起事务内从服务端离职单取值。
 *
 * <p>字段与取值口径：
 * <ul>
 *   <li>{@code applicantId} 申请人（人员）、{@code applicantDeptId} 申请部门（部门）：由快照服务
 *       按服务端解析的提交人（人事操作员）及其部门写入，这里声明字段使业务目录可见；申请部门
 *       仍是提交人所在部门，不因代办员工而改变；</li>
 *   <li>{@code employeeDeptId} 所属部门（部门）：取离职单上提交时固化的员工部门快照；</li>
 *   <li>{@code leaveDate} 离职日期（日期）：取离职单的离职日期。</li>
 * </ul>
 * 离职原因与交接说明不进入字段目录。离职单不存在、员工或所属部门/离职日期缺失时按 201
 * 「条件字段映射失败」明确阻止发起，绝不返回空值让流程误走默认分支。提交人部门缺失不阻断
 * 发起（用户可不挂部门），快照按空值处理。
 */
@Component
public class HrResignConditionFieldProvider implements ConditionFieldProvider {

    public static final String APPLICANT_FIELD = ConditionSnapshot.APPLICANT_ID_FIELD;
    public static final String APPLICANT_DEPT_FIELD = ConditionSnapshot.APPLICANT_DEPT_ID_FIELD;
    public static final String EMPLOYEE_DEPT_FIELD = "employeeDeptId";
    public static final String LEAVE_DATE_FIELD = "leaveDate";

    private static final String MAPPING_FAILURE = "条件字段映射失败：";

    private final HrResignRepository resignRepository;
    private final SysUserService userService;

    public HrResignConditionFieldProvider(HrResignRepository resignRepository,
                                          SysUserService userService) {
        this.resignRepository = resignRepository;
        this.userService = userService;
    }

    @Override
    public String businessType() {
        return HrBusinessTypes.RESIGN;
    }

    @Override
    public List<ConditionFieldDefinition> fields() {
        return List.of(
                ConditionFieldDefinition.of(APPLICANT_FIELD, "申请人", ConditionFieldType.USER),
                ConditionFieldDefinition.of(APPLICANT_DEPT_FIELD, "申请部门", ConditionFieldType.DEPT),
                ConditionFieldDefinition.of(EMPLOYEE_DEPT_FIELD, "所属部门", ConditionFieldType.DEPT),
                ConditionFieldDefinition.of(LEAVE_DATE_FIELD, "离职日期", ConditionFieldType.DATE));
    }

    @Override
    public Map<String, Object> values(BusinessConditionContext context) {
        if (context == null || context.businessId() == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "缺少离职单标识");
        }
        HrResign resign = resignRepository.getById(context.businessId());
        if (resign == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "离职单不存在");
        }
        Long employeeId = resign.getEmployeeId();
        if (employeeId == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "员工缺失");
        }
        Long deptId = resign.getDeptId();
        if (deptId == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "所属部门缺失");
        }
        LocalDate leaveDate = resign.getLeaveDate();
        if (leaveDate == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "离职日期缺失");
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(EMPLOYEE_DEPT_FIELD, String.valueOf(deptId));
        values.put(LEAVE_DATE_FIELD, leaveDate);
        values.put(APPLICANT_FIELD, context.applicantId() == null
                ? null : String.valueOf(context.applicantId()));
        values.put(APPLICANT_DEPT_FIELD, operatorDeptId(context.applicantId()));
        return values;
    }

    private String operatorDeptId(Long operatorId) {
        if (operatorId == null) {
            return null;
        }
        SysUser operator = userService.getById(operatorId);
        return operator == null || operator.getDeptId() == null
                ? null : String.valueOf(operator.getDeptId());
    }
}
