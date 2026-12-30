package com.lautung.lingshu.oa.attendance.condition;

import com.lautung.lingshu.oa.attendance.calendar.AttendanceCalendar;
import com.lautung.lingshu.oa.attendance.calendar.AttendanceCalendarView;
import com.lautung.lingshu.oa.attendance.repository.AttendanceOvertimeRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceBusinessTypes;
import com.lautung.lingshu.oa.model.attendance.AttendanceDayType;
import com.lautung.lingshu.oa.model.attendance.AttendanceOvertime;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldProvider;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 加班单条件字段提供方（#594，ADR 0091/0094）：声明加班单可参与判断的字段，并在发起
 * 事务内从服务端可信数据取值。
 *
 * <p>字段与取值口径：
 * <ul>
 *   <li>{@code applicantId} 申请人（人员）、{@code applicantDeptId} 申请部门（部门）：由快照服务
 *       按服务端解析的申请人/组织数据写入，这里声明字段使业务目录可见；</li>
 *   <li>{@code overtimeDate} 加班日期（日期）：取加班单上的同日日期，不读客户端表单或摘要；</li>
 *   <li>{@code overtimeHours} 加班时长（数字）：取提交时由服务端按起止时刻定稿并落库的同日小时数
 *       （{@code attendance_overtime.hours}），受理时冻结进审批快照，后续修改单据不重算；</li>
 *   <li>{@code dayType} 日类型（单选）：按既有考勤日历（成员/考勤组/节假日）判定加班日期的日类型，
 *       选项为工作日/休息日/休假日/补班日。未加入考勤组时日历不可判定，快照按空值处理，不阻断
 *       加班发起（加班允许休息日且不要求入组）；引用日类型的普通比较不命中，走默认分支。</li>
 * </ul>
 * 事由不进入字段目录。加班单不存在、申请人不一致、日期或定稿时长缺失时按 201「条件字段映射
 * 失败」明确阻止发起，绝不返回空值让流程误走默认分支。申请人部门缺失不阻断发起（用户可不挂部门），
 * 快照按空值处理。
 */
@Component
public class AttendanceOvertimeConditionFieldProvider implements ConditionFieldProvider {

    public static final String APPLICANT_FIELD = ConditionSnapshot.APPLICANT_ID_FIELD;
    public static final String APPLICANT_DEPT_FIELD = ConditionSnapshot.APPLICANT_DEPT_ID_FIELD;
    public static final String OVERTIME_DATE_FIELD = "overtimeDate";
    public static final String OVERTIME_HOURS_FIELD = "overtimeHours";
    public static final String DAY_TYPE_FIELD = "dayType";

    public static final String DAY_TYPE_WORKDAY = "WORKDAY";
    public static final String DAY_TYPE_REST = "REST";
    public static final String DAY_TYPE_HOLIDAY = "HOLIDAY";
    public static final String DAY_TYPE_MAKEUP = "MAKEUP";

    private static final String MAPPING_FAILURE = "条件字段映射失败：";

    private final AttendanceOvertimeRepository overtimeRepository;
    private final AttendanceUserRepository userRepository;
    private final AttendanceCalendar calendar;

    public AttendanceOvertimeConditionFieldProvider(AttendanceOvertimeRepository overtimeRepository,
                                                    AttendanceUserRepository userRepository,
                                                    AttendanceCalendar calendar) {
        this.overtimeRepository = overtimeRepository;
        this.userRepository = userRepository;
        this.calendar = calendar;
    }

    @Override
    public String businessType() {
        return AttendanceBusinessTypes.OVERTIME;
    }

    @Override
    public List<ConditionFieldDefinition> fields() {
        return List.of(
                ConditionFieldDefinition.of(APPLICANT_FIELD, "申请人", ConditionFieldType.USER),
                ConditionFieldDefinition.of(APPLICANT_DEPT_FIELD, "申请部门", ConditionFieldType.DEPT),
                ConditionFieldDefinition.of(OVERTIME_DATE_FIELD, "加班日期", ConditionFieldType.DATE),
                ConditionFieldDefinition.of(OVERTIME_HOURS_FIELD, "加班时长", ConditionFieldType.NUMBER),
                ConditionFieldDefinition.of(DAY_TYPE_FIELD, "日类型", ConditionFieldType.OPTION,
                        dayTypeOptions()));
    }

    @Override
    public Map<String, Object> values(BusinessConditionContext context) {
        if (context == null || context.businessId() == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "缺少加班单标识");
        }
        AttendanceOvertime overtime = overtimeRepository.getById(context.businessId());
        if (overtime == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "加班单不存在");
        }
        Long applicantId = overtime.getApplicantId();
        if (applicantId == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "申请人缺失");
        }
        if (context.applicantId() != null && !context.applicantId().equals(applicantId)) {
            throw new BusinessException(201, MAPPING_FAILURE + "申请人与加班单不一致");
        }
        LocalDate overtimeDate = overtime.getOvertimeDate();
        if (overtimeDate == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "加班日期缺失");
        }
        BigDecimal hours = overtime.getHours();
        if (hours == null || hours.signum() <= 0) {
            throw new BusinessException(201, MAPPING_FAILURE + "加班时长缺失");
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(OVERTIME_DATE_FIELD, overtimeDate);
        values.put(OVERTIME_HOURS_FIELD, hours);
        values.put(DAY_TYPE_FIELD, dayTypeValue(applicantId, overtimeDate));
        values.put(APPLICANT_FIELD, String.valueOf(applicantId));
        values.put(APPLICANT_DEPT_FIELD, applicantDeptId(applicantId));
        return values;
    }

    /** 既有考勤日历对加班日期给出的日类型；未入组（NONE）不可判定，按空值处理。 */
    private String dayTypeValue(Long applicantId, LocalDate overtimeDate) {
        AttendanceCalendarView view = calendar.open(applicantId, overtimeDate, overtimeDate);
        return switch (view.dayType(overtimeDate)) {
            case AttendanceDayType.WORKDAY -> DAY_TYPE_WORKDAY;
            case AttendanceDayType.REST -> DAY_TYPE_REST;
            case AttendanceDayType.HOLIDAY -> DAY_TYPE_HOLIDAY;
            case AttendanceDayType.MAKEUP -> DAY_TYPE_MAKEUP;
            default -> null;
        };
    }

    private static List<ConditionFieldDefinition.Option> dayTypeOptions() {
        return List.of(
                new ConditionFieldDefinition.Option("工作日", DAY_TYPE_WORKDAY),
                new ConditionFieldDefinition.Option("休息日", DAY_TYPE_REST),
                new ConditionFieldDefinition.Option("休假日", DAY_TYPE_HOLIDAY),
                new ConditionFieldDefinition.Option("补班日", DAY_TYPE_MAKEUP));
    }

    private String applicantDeptId(Long applicantId) {
        SysUser user = userRepository.getById(applicantId);
        return user == null || user.getDeptId() == null ? null : String.valueOf(user.getDeptId());
    }
}
