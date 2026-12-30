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
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldProvider;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 调岗单条件字段提供方（#595，ADR 0091/0094）：人事代办调岗时，提交人与涉及员工分开表示，
 * 并在发起事务内从服务端调岗单取值。
 *
 * <p>字段与取值口径：
 * <ul>
 *   <li>{@code applicantId} 申请人（人员）、{@code applicantDeptId} 申请部门（部门）：由快照服务
 *       按服务端解析的提交人（人事操作员）及其部门写入，这里声明字段使业务目录可见；申请部门
 *       仍是提交人所在部门，不因代办员工而改变；</li>
 *   <li>{@code employeeDeptId} 员工原部门（部门）：取调岗单上提交时固化的员工部门快照；</li>
 *   <li>{@code newDeptId} 目标部门（部门）：取调岗单的新部门；</li>
 *   <li>{@code newPostId} 目标岗位（单选）：取调岗单的新岗位，候选项为全部未删岗位（含停用岗位，
 *       历史条件仍可显示与解释）；</li>
 *   <li>{@code effectiveDate} 生效日期（日期）：取调岗单的生效日期。</li>
 * </ul>
 * 调岗单不存在、员工或任一组织/日期字段缺失时按 201「条件字段映射失败」明确阻止发起，
 * 绝不返回空值让流程误走默认分支。提交人部门缺失不阻断发起（用户可不挂部门），快照按空值处理。
 */
@Component
public class HrTransferConditionFieldProvider implements ConditionFieldProvider {

    public static final String APPLICANT_FIELD = ConditionSnapshot.APPLICANT_ID_FIELD;
    public static final String APPLICANT_DEPT_FIELD = ConditionSnapshot.APPLICANT_DEPT_ID_FIELD;
    public static final String EMPLOYEE_DEPT_FIELD = "employeeDeptId";
    public static final String NEW_DEPT_FIELD = "newDeptId";
    public static final String NEW_POST_FIELD = "newPostId";
    public static final String EFFECTIVE_DATE_FIELD = "effectiveDate";

    private static final String MAPPING_FAILURE = "条件字段映射失败：";

    private final HrTransferRepository transferRepository;
    private final SysPostService postService;
    private final SysUserService userService;

    public HrTransferConditionFieldProvider(HrTransferRepository transferRepository,
                                            SysPostService postService,
                                            SysUserService userService) {
        this.transferRepository = transferRepository;
        this.postService = postService;
        this.userService = userService;
    }

    @Override
    public String businessType() {
        return HrBusinessTypes.TRANSFER;
    }

    @Override
    public List<ConditionFieldDefinition> fields() {
        return List.of(
                ConditionFieldDefinition.of(APPLICANT_FIELD, "申请人", ConditionFieldType.USER),
                ConditionFieldDefinition.of(APPLICANT_DEPT_FIELD, "申请部门", ConditionFieldType.DEPT),
                ConditionFieldDefinition.of(EMPLOYEE_DEPT_FIELD, "员工原部门", ConditionFieldType.DEPT),
                ConditionFieldDefinition.of(NEW_DEPT_FIELD, "目标部门", ConditionFieldType.DEPT),
                ConditionFieldDefinition.of(NEW_POST_FIELD, "目标岗位", ConditionFieldType.OPTION,
                        postOptions()),
                ConditionFieldDefinition.of(EFFECTIVE_DATE_FIELD, "生效日期", ConditionFieldType.DATE));
    }

    @Override
    public Map<String, Object> values(BusinessConditionContext context) {
        if (context == null || context.businessId() == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "缺少调岗单标识");
        }
        HrTransfer transfer = transferRepository.getById(context.businessId());
        if (transfer == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "调岗单不存在");
        }
        Long employeeId = transfer.getEmployeeId();
        if (employeeId == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "员工缺失");
        }
        Long oldDeptId = transfer.getDeptId();
        if (oldDeptId == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "员工原部门缺失");
        }
        Long newDeptId = transfer.getNewDeptId();
        if (newDeptId == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "目标部门缺失");
        }
        Long newPostId = transfer.getNewPostId();
        if (newPostId == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "目标岗位缺失");
        }
        LocalDate effectiveDate = transfer.getEffectiveDate();
        if (effectiveDate == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "生效日期缺失");
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(EMPLOYEE_DEPT_FIELD, String.valueOf(oldDeptId));
        values.put(NEW_DEPT_FIELD, String.valueOf(newDeptId));
        values.put(NEW_POST_FIELD, String.valueOf(newPostId));
        values.put(EFFECTIVE_DATE_FIELD, effectiveDate);
        values.put(APPLICANT_FIELD, context.applicantId() == null
                ? null : String.valueOf(context.applicantId()));
        values.put(APPLICANT_DEPT_FIELD, operatorDeptId(context.applicantId()));
        return values;
    }

    private List<ConditionFieldDefinition.Option> postOptions() {
        List<SysPost> posts = postService.list();
        if (posts == null) {
            return List.of();
        }
        return posts.stream()
                .filter(post -> post != null && post.getId() != null)
                .sorted(Comparator.comparing(SysPost::getSortValue,
                                Comparator.nullsLast(Integer::compareTo))
                        .thenComparing(SysPost::getId))
                .map(HrTransferConditionFieldProvider::optionOf)
                .toList();
    }

    private static ConditionFieldDefinition.Option optionOf(SysPost post) {
        String value = String.valueOf(post.getId());
        String label = StringUtils.hasText(post.getName()) ? post.getName() : value;
        return new ConditionFieldDefinition.Option(label, value);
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
