package com.lautung.lingshu.oa.attendance.condition;

import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveTypeRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceBusinessTypes;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeave;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveType;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldProvider;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 请假单条件字段提供方（#593，ADR 0091/0094）：声明请假单可参与判断的字段，并在
 * 发起事务内从服务端可信数据取值。
 *
 * <p>字段与取值口径：
 * <ul>
 *   <li>{@code applicantId} 申请人（人员）、{@code applicantDeptId} 申请部门（部门）：由快照服务
 *       按服务端解析的申请人/组织数据写入，这里声明字段使业务目录可见；</li>
 *   <li>{@code leaveTypeId} 假期类型（单选）：取请假单上的假期类型标识，候选项为全部未删假期
 *       类型（含停用类型，历史条件仍可显示与解释）；</li>
 *   <li>{@code leaveDays} 请假天数、{@code leaveHours} 请假小时数（数字）：取请假单提交时由
 *       考勤日历与班次定稿并落库的值（休假日剔除、补班日照算），受理时冻结进审批快照；
 *       后续调整日历不重算，撤回重提重新定稿。</li>
 * </ul>
 * 请假单不存在、申请人不一致、假期类型或定稿天数/小时数缺失时按 201「条件字段映射失败」
 * 明确阻止发起，绝不返回空值让流程误走默认分支。申请人部门缺失不阻断发起（用户可不挂部门），
 * 快照按空值处理。
 */
@Component
public class AttendanceLeaveConditionFieldProvider implements ConditionFieldProvider {

    public static final String APPLICANT_FIELD = ConditionSnapshot.APPLICANT_ID_FIELD;
    public static final String APPLICANT_DEPT_FIELD = ConditionSnapshot.APPLICANT_DEPT_ID_FIELD;
    public static final String LEAVE_TYPE_FIELD = "leaveTypeId";
    public static final String LEAVE_DAYS_FIELD = "leaveDays";
    public static final String LEAVE_HOURS_FIELD = "leaveHours";

    private static final String MAPPING_FAILURE = "条件字段映射失败：";

    private final AttendanceLeaveRepository leaveRepository;
    private final AttendanceLeaveTypeRepository leaveTypeRepository;
    private final AttendanceUserRepository userRepository;

    public AttendanceLeaveConditionFieldProvider(AttendanceLeaveRepository leaveRepository,
                                                 AttendanceLeaveTypeRepository leaveTypeRepository,
                                                 AttendanceUserRepository userRepository) {
        this.leaveRepository = leaveRepository;
        this.leaveTypeRepository = leaveTypeRepository;
        this.userRepository = userRepository;
    }

    @Override
    public String businessType() {
        return AttendanceBusinessTypes.LEAVE;
    }

    @Override
    public List<ConditionFieldDefinition> fields() {
        return List.of(
                ConditionFieldDefinition.of(APPLICANT_FIELD, "申请人", ConditionFieldType.USER),
                ConditionFieldDefinition.of(APPLICANT_DEPT_FIELD, "申请部门", ConditionFieldType.DEPT),
                ConditionFieldDefinition.of(LEAVE_TYPE_FIELD, "假期类型", ConditionFieldType.OPTION,
                        leaveTypeOptions()),
                ConditionFieldDefinition.of(LEAVE_DAYS_FIELD, "请假天数", ConditionFieldType.NUMBER),
                ConditionFieldDefinition.of(LEAVE_HOURS_FIELD, "请假小时数", ConditionFieldType.NUMBER));
    }

    @Override
    public Map<String, Object> values(BusinessConditionContext context) {
        if (context == null || context.businessId() == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "缺少请假单标识");
        }
        AttendanceLeave leave = leaveRepository.getById(context.businessId());
        if (leave == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "请假单不存在");
        }
        Long applicantId = leave.getApplicantId();
        if (applicantId == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "申请人缺失");
        }
        if (context.applicantId() != null && !context.applicantId().equals(applicantId)) {
            throw new BusinessException(201, MAPPING_FAILURE + "申请人与请假单不一致");
        }
        Long leaveTypeId = leave.getLeaveTypeId();
        if (leaveTypeId == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "假期类型缺失");
        }
        Integer days = leave.getDays();
        if (days == null || days <= 0) {
            throw new BusinessException(201, MAPPING_FAILURE + "请假天数缺失");
        }
        BigDecimal hours = leave.getHours();
        if (hours == null || hours.signum() <= 0) {
            throw new BusinessException(201, MAPPING_FAILURE + "请假小时数缺失");
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(LEAVE_TYPE_FIELD, String.valueOf(leaveTypeId));
        values.put(LEAVE_DAYS_FIELD, days);
        values.put(LEAVE_HOURS_FIELD, hours);
        values.put(APPLICANT_FIELD, String.valueOf(applicantId));
        values.put(APPLICANT_DEPT_FIELD, applicantDeptId(applicantId));
        return values;
    }

    private List<ConditionFieldDefinition.Option> leaveTypeOptions() {
        return leaveTypeRepository.listAllOrderedBySortNo().stream()
                .filter(type -> type != null && type.getId() != null)
                .map(AttendanceLeaveConditionFieldProvider::optionOf)
                .toList();
    }

    private static ConditionFieldDefinition.Option optionOf(AttendanceLeaveType type) {
        String value = String.valueOf(type.getId());
        String label = StringUtils.hasText(type.getName()) ? type.getName() : value;
        return new ConditionFieldDefinition.Option(label, value);
    }

    private String applicantDeptId(Long applicantId) {
        SysUser user = userRepository.getById(applicantId);
        return user == null || user.getDeptId() == null ? null : String.valueOf(user.getDeptId());
    }
}
