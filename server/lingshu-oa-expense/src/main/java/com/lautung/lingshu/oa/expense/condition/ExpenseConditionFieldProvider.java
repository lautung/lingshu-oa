package com.lautung.lingshu.oa.expense.condition;

import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.expense.application.ExpenseClaimTotalCalculator;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimItemRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimItem;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldProvider;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.vo.system.DictDataVo;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 报销单条件字段提供方（#577，ADR 0091/0094）：声明真实报销单可参与判断的字段，并在
 * 发起事务内从服务端可信数据取值。
 *
 * <p>字段与取值口径：
 * <ul>
 *   <li>{@code totalAmount} 报销合计（金额）：由服务端按费用明细重算，沿用提交校验的同一口径，
 *       绝不读取客户端提交的单头金额；</li>
 *   <li>{@code applicantDeptId} 申请部门（部门）：取单据提交时固化的部门快照，缺省回退申请人当前部门；</li>
 *   <li>{@code applicantId} 申请人（人员）：取单据上的申请人标识。</li>
 * </ul>
 * 报销单不存在、申请人/部门缺失或明细合计无法重算时按 201「条件字段映射失败」明确阻止发起，
 * 绝不返回空值让流程误走默认分支。
 */
@Component
public class ExpenseConditionFieldProvider implements ConditionFieldProvider {

    public static final String TOTAL_AMOUNT_FIELD = "totalAmount";
    public static final String APPLICANT_DEPT_FIELD = ConditionSnapshot.APPLICANT_DEPT_ID_FIELD;
    public static final String APPLICANT_FIELD = ConditionSnapshot.APPLICANT_ID_FIELD;

    private static final String EXPENSE_TYPE_DICT = "expense_type";
    private static final String MAPPING_FAILURE = "条件字段映射失败：";

    private final ExpenseClaimRepository claimRepository;
    private final ExpenseClaimItemRepository itemRepository;
    private final ExpenseUserRepository userRepository;
    private final SysDictService dictService;

    public ExpenseConditionFieldProvider(ExpenseClaimRepository claimRepository,
                                         ExpenseClaimItemRepository itemRepository,
                                         ExpenseUserRepository userRepository,
                                         SysDictService dictService) {
        this.claimRepository = claimRepository;
        this.itemRepository = itemRepository;
        this.userRepository = userRepository;
        this.dictService = dictService;
    }

    @Override
    public String businessType() {
        return ExpenseBusinessTypes.CLAIM;
    }

    @Override
    public List<ConditionFieldDefinition> fields() {
        return List.of(
                ConditionFieldDefinition.of(TOTAL_AMOUNT_FIELD, "报销合计", ConditionFieldType.AMOUNT),
                ConditionFieldDefinition.of(APPLICANT_DEPT_FIELD, "申请部门", ConditionFieldType.DEPT),
                ConditionFieldDefinition.of(APPLICANT_FIELD, "申请人", ConditionFieldType.USER));
    }

    @Override
    public Map<String, Object> values(BusinessConditionContext context) {
        if (context == null || context.businessId() == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "缺少报销单标识");
        }
        ExpenseClaim claim = claimRepository.getById(context.businessId());
        if (claim == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "报销单不存在");
        }
        Long applicantId = claim.getApplicantId();
        if (applicantId == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "申请人缺失");
        }
        if (context.applicantId() != null && !context.applicantId().equals(applicantId)) {
            throw new BusinessException(201, MAPPING_FAILURE + "申请人与报销单不一致");
        }
        Long deptId = claim.getDeptId() != null
                ? claim.getDeptId() : userRepository.findDeptId(applicantId);
        if (deptId == null) {
            throw new BusinessException(201, MAPPING_FAILURE + "申请部门缺失");
        }
        BigDecimal totalAmount;
        try {
            List<ExpenseClaimItem> items = itemRepository.listByClaimId(claim.getId());
            totalAmount = ExpenseClaimTotalCalculator.recompute(
                    items, enabledExpenseTypes(), LocalDate.now());
        } catch (BusinessException invalidItems) {
            throw new BusinessException(201, MAPPING_FAILURE + invalidItems.getMessage());
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(TOTAL_AMOUNT_FIELD, totalAmount);
        values.put(APPLICANT_DEPT_FIELD, String.valueOf(deptId));
        values.put(APPLICANT_FIELD, String.valueOf(applicantId));
        return values;
    }

    private Set<String> enabledExpenseTypes() {
        List<DictDataVo> dict = dictService.findEnabledData(EXPENSE_TYPE_DICT);
        return dict == null ? Set.of()
                : dict.stream().map(DictDataVo::dictValue).collect(Collectors.toSet());
    }
}
