package com.lautung.lingshu.oa.expense.condition;

import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.expense.application.ExpenseClaimTotalCalculator;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimItemRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseInvoiceRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimItem;
import com.lautung.lingshu.oa.model.expense.ExpenseInvoice;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.process.attachment.AttachmentView;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldProvider;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionOperator;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.vo.system.DictDataVo;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
 *   <li>{@code applicantId} 申请人（人员）：取单据上的申请人标识；</li>
 *   <li>{@code itemCount} 明细数量（数字）、{@code maxItemAmount} 单笔最高金额（金额）：
 *       与合计共用同一份明细校验口径（#596）；</li>
 *   <li>{@code expenseTypes} 任一费用类型（多选，仅开放「包含任一」）：值为明细中出现过的
 *       费用类型集合（去重），判断任一明细费用类型命中阈值；</li>
 *   <li>{@code hasAttachment} 是否有附件（布尔）、{@code attachmentCount} 附件数量（数字）：
 *       只从服务端发票附件登记统计发起时已确认的附件数量，不读取文件名或内容（#596）。</li>
 * </ul>
 * 报销单不存在、申请人/部门缺失或明细合计无法重算时按 201「条件字段映射失败」明确阻止发起，
 * 绝不返回空值让流程误走默认分支。
 */
@Component
public class ExpenseConditionFieldProvider implements ConditionFieldProvider {

    public static final String TOTAL_AMOUNT_FIELD = "totalAmount";
    public static final String APPLICANT_DEPT_FIELD = ConditionSnapshot.APPLICANT_DEPT_ID_FIELD;
    public static final String APPLICANT_FIELD = ConditionSnapshot.APPLICANT_ID_FIELD;
    public static final String ITEM_COUNT_FIELD = "itemCount";
    public static final String MAX_ITEM_AMOUNT_FIELD = "maxItemAmount";
    public static final String EXPENSE_TYPES_FIELD = "expenseTypes";
    public static final String HAS_ATTACHMENT_FIELD = "hasAttachment";
    public static final String ATTACHMENT_COUNT_FIELD = "attachmentCount";

    private static final String EXPENSE_TYPE_DICT = "expense_type";
    private static final String MAPPING_FAILURE = "条件字段映射失败：";

    private final ExpenseClaimRepository claimRepository;
    private final ExpenseClaimItemRepository itemRepository;
    private final ExpenseInvoiceRepository invoiceRepository;
    private final ExpenseUserRepository userRepository;
    private final SysDictService dictService;
    private final AttachmentService attachmentService;

    public ExpenseConditionFieldProvider(ExpenseClaimRepository claimRepository,
                                         ExpenseClaimItemRepository itemRepository,
                                         ExpenseInvoiceRepository invoiceRepository,
                                         ExpenseUserRepository userRepository,
                                         SysDictService dictService,
                                         AttachmentService attachmentService) {
        this.claimRepository = claimRepository;
        this.itemRepository = itemRepository;
        this.invoiceRepository = invoiceRepository;
        this.userRepository = userRepository;
        this.dictService = dictService;
        this.attachmentService = attachmentService;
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
                ConditionFieldDefinition.of(APPLICANT_FIELD, "申请人", ConditionFieldType.USER),
                ConditionFieldDefinition.of(ITEM_COUNT_FIELD, "明细数量", ConditionFieldType.NUMBER),
                ConditionFieldDefinition.of(MAX_ITEM_AMOUNT_FIELD, "单笔最高金额", ConditionFieldType.AMOUNT),
                ConditionFieldDefinition.of(EXPENSE_TYPES_FIELD, "任一费用类型",
                        ConditionFieldType.MULTI_OPTION,
                        List.of(ConditionOperator.CONTAINS_ANY),
                        expenseTypeOptions()),
                ConditionFieldDefinition.of(HAS_ATTACHMENT_FIELD, "是否有附件", ConditionFieldType.BOOLEAN),
                ConditionFieldDefinition.of(ATTACHMENT_COUNT_FIELD, "附件数量", ConditionFieldType.NUMBER));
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
        ExpenseClaimTotalCalculator.Summary summary;
        List<String> expenseTypes;
        try {
            List<ExpenseClaimItem> items = itemRepository.listByClaimId(claim.getId());
            summary = ExpenseClaimTotalCalculator.summarize(
                    items, enabledExpenseTypes(), LocalDate.now());
            Set<String> distinctTypes = new LinkedHashSet<>();
            for (ExpenseClaimItem item : items) {
                distinctTypes.add(item.getExpenseType());
            }
            expenseTypes = List.copyOf(distinctTypes);
        } catch (BusinessException invalidItems) {
            throw new BusinessException(201, MAPPING_FAILURE + invalidItems.getMessage());
        }
        int attachmentCount = countInitiationAttachments(claim.getId());
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(TOTAL_AMOUNT_FIELD, summary.totalAmount());
        values.put(ITEM_COUNT_FIELD, summary.itemCount());
        values.put(MAX_ITEM_AMOUNT_FIELD, summary.maxItemAmount());
        values.put(EXPENSE_TYPES_FIELD, expenseTypes);
        values.put(HAS_ATTACHMENT_FIELD, attachmentCount > 0);
        values.put(ATTACHMENT_COUNT_FIELD, attachmentCount);
        values.put(APPLICANT_DEPT_FIELD, String.valueOf(deptId));
        values.put(APPLICANT_FIELD, String.valueOf(applicantId));
        return values;
    }

    /** 发起时已确认的发票附件数量：只数服务端附件登记，不读取文件名、内容或 OCR。 */
    private int countInitiationAttachments(Long claimId) {
        List<ExpenseInvoice> invoices = invoiceRepository.listByClaimId(claimId);
        if (invoices == null || invoices.isEmpty()) {
            return 0;
        }
        List<Long> invoiceIds = new ArrayList<>();
        for (ExpenseInvoice invoice : invoices) {
            if (invoice != null && invoice.getId() != null) {
                invoiceIds.add(invoice.getId());
            }
        }
        if (invoiceIds.isEmpty()) {
            return 0;
        }
        Map<Long, List<AttachmentView>> attachmentsByInvoice = attachmentService
                .listAttachedBusinessViews(ExpenseBusinessTypes.INVOICE_ATTACHMENT, invoiceIds);
        int count = 0;
        if (attachmentsByInvoice != null) {
            for (List<AttachmentView> views : attachmentsByInvoice.values()) {
                if (views != null) {
                    count += views.size();
                }
            }
        }
        return count;
    }

    private List<ConditionFieldDefinition.Option> expenseTypeOptions() {
        List<DictDataVo> dict = dictService.findEnabledData(EXPENSE_TYPE_DICT);
        if (dict == null) {
            return List.of();
        }
        List<ConditionFieldDefinition.Option> options = new ArrayList<>();
        for (DictDataVo data : dict) {
            if (data == null || data.dictValue() == null || data.dictValue().isBlank()) {
                continue;
            }
            String label = data.dictLabel() == null || data.dictLabel().isBlank()
                    ? data.dictValue() : data.dictLabel();
            options.add(new ConditionFieldDefinition.Option(label, data.dictValue()));
        }
        return options;
    }

    private Set<String> enabledExpenseTypes() {
        List<DictDataVo> dict = dictService.findEnabledData(EXPENSE_TYPE_DICT);
        return dict == null ? Set.of()
                : dict.stream().map(DictDataVo::dictValue).collect(Collectors.toSet());
    }
}
