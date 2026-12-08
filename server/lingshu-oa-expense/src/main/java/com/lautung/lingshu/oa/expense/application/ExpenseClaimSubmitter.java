package com.lautung.lingshu.oa.expense.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.expense.mapper.ExpenseClaimItemMapper;
import com.lautung.lingshu.oa.expense.mapper.ExpenseClaimMapper;
import com.lautung.lingshu.oa.expense.mapper.ExpenseInvoiceMapper;
import com.lautung.lingshu.oa.expense.mapper.ExpenseUserMapper;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimItem;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimStatus;
import com.lautung.lingshu.oa.model.expense.ExpenseInvoice;
import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.process.attachment.AttachmentMapper;
import com.lautung.lingshu.oa.vo.process.BusinessAttachmentSnapshot;
import com.lautung.lingshu.oa.vo.system.DictDataVo;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 报销单提交适配器（#385，ADR 0072/0075）：提交前的全部领域复核、部门重快照、合计重算、
 * 摘要文案与发票附件收集，以及两个状态 CAS。
 *
 * <p>提交复核（每次提交/重提都重跑）：
 * <ul>
 *   <li>申请人当前有 dept_id（无部门 201）；</li>
 *   <li>reason 非空且 ≤255；</li>
 *   <li>明细 1..50 条且每条合法（日期不晚于今天、费用类型启用、金额 > 0 两位小数）；</li>
 *   <li>合计按明细重算；</li>
 *   <li>每张发票至少要有文件或发票号之一（业务附件 ATTACHED 或 invoice_no 非空）。</li>
 * </ul>
 * 摘要文案写进审批 {@code formShowData}：单号、申请人、部门快照、事由、合计、明细条数与逐条文本。
 */
@Component
public class ExpenseClaimSubmitter implements ExpenseSubmitter {

    private static final String EXPENSE_TYPE_DICT = "expense_type";
    private static final int MAX_ITEMS = 50;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final ExpenseClaimMapper claimMapper;

    private final ExpenseClaimItemMapper itemMapper;

    private final ExpenseInvoiceMapper invoiceMapper;

    private final ExpenseUserMapper userMapper;

    private final SysDictService dictService;

    private final AttachmentMapper attachmentMapper;

    public ExpenseClaimSubmitter(ExpenseClaimMapper claimMapper,
                                ExpenseClaimItemMapper itemMapper,
                                ExpenseInvoiceMapper invoiceMapper,
                                ExpenseUserMapper userMapper,
                                SysDictService dictService,
                                AttachmentMapper attachmentMapper) {
        this.claimMapper = claimMapper;
        this.itemMapper = itemMapper;
        this.invoiceMapper = invoiceMapper;
        this.userMapper = userMapper;
        this.dictService = dictService;
        this.attachmentMapper = attachmentMapper;
    }

    @Override
    public String businessType() {
        return ExpenseBusinessTypes.CLAIM;
    }

    @Override
    public ExpenseSubmitSnapshot load(Long id) {
        if (id == null) {
            return null;
        }
        ExpenseClaim claim = claimMapper.selectById(id);
        if (claim == null) {
            return null;
        }
        return new ExpenseSubmitSnapshot(
                claim, claim.getId(), claim.getApplicantId(),
                ExpenseClaimStatus.fromCode(claim.getStatus()));
    }

    @Override
    public ExpenseSubmitSnapshot loadOwn(Long applicantId, Long id) {
        ExpenseSubmitSnapshot snapshot = load(id);
        if (snapshot == null || !snapshot.applicantId().equals(applicantId)) {
            throw new BusinessException(201, "报销单不存在");
        }
        return snapshot;
    }

    @Override
    public ExpenseSubmitPlan prepareSubmit(ExpenseSubmitSnapshot document) {
        ExpenseClaim claim = document.claim();
        Long deptId = userMapper.selectDeptId(document.applicantId());
        if (deptId == null) {
            throw new BusinessException(201, "申请人没有所属部门，不能提交报销单");
        }
        String reason = claim.getReason() == null ? null : claim.getReason().trim();
        if (!StringUtils.hasText(reason)) {
            throw new BusinessException(201, "报销事由不能为空");
        }
        if (reason.length() > 255) {
            throw new BusinessException(201, "报销事由不能超过 255 个字符");
        }

        List<ExpenseClaimItem> items = itemMapper.selectList(
                new LambdaQueryWrapper<ExpenseClaimItem>()
                        .eq(ExpenseClaimItem::getClaimId, claim.getId())
                        .orderByAsc(ExpenseClaimItem::getSortNo)
                        .orderByAsc(ExpenseClaimItem::getId));
        if (items.isEmpty()) {
            throw new BusinessException(201, "至少需要一条费用明细");
        }
        if (items.size() > MAX_ITEMS) {
            throw new BusinessException(201, "费用明细不能超过 " + MAX_ITEMS + " 条");
        }
        Set<String> enabledTypes = enabledExpenseTypes();
        LocalDate today = LocalDate.now();
        BigDecimal total = BigDecimal.ZERO;
        for (ExpenseClaimItem item : items) {
            if (item.getExpenseDate() == null || item.getExpenseDate().isAfter(today)) {
                throw new BusinessException(201, "费用发生日期不合法");
            }
            if (item.getExpenseType() == null || !enabledTypes.contains(item.getExpenseType())) {
                throw new BusinessException(201, "费用类型不合法");
            }
            if (item.getAmount() == null || item.getAmount().signum() <= 0) {
                throw new BusinessException(201, "费用金额必须大于 0");
            }
            total = total.add(item.getAmount());
        }
        total = total.setScale(2, RoundingMode.HALF_UP);

        List<ExpenseInvoice> invoices = invoiceMapper.selectList(
                new LambdaQueryWrapper<ExpenseInvoice>()
                        .eq(ExpenseInvoice::getClaimId, claim.getId())
                        .orderByAsc(ExpenseInvoice::getSortNo)
                        .orderByAsc(ExpenseInvoice::getId));
        List<BusinessAttachmentSnapshot> attachmentSnapshots = new ArrayList<>();
        for (ExpenseInvoice invoice : invoices) {
            List<Long> invoiceAttachmentIds = invoiceAttachmentIds(invoice.getId());
            if (invoiceAttachmentIds.isEmpty() && !StringUtils.hasText(invoice.getInvoiceNo())) {
                throw new BusinessException(201, "每张发票至少要上传文件或填写发票号");
            }
            if (!invoiceAttachmentIds.isEmpty()) {
                attachmentSnapshots.add(BusinessAttachmentSnapshot.of(
                        ExpenseBusinessTypes.INVOICE_ATTACHMENT, invoice.getId(), invoiceAttachmentIds));
            }
        }

        ExpenseClaim snapshot = new ExpenseClaim();
        snapshot.setDeptId(deptId);
        snapshot.setTotalAmount(total);
        String summary = summaryText(claim.getId(), document.applicantId(), deptId, reason,
                total, items, enabledTypeLabels());
        return new ExpenseSubmitPlan(snapshot, summary, attachmentSnapshots);
    }

    @Override
    public int casMarkSubmitted(Long id, ExpenseClaim snapshot, Date submitTime) {
        return claimMapper.update(null, new LambdaUpdateWrapper<ExpenseClaim>()
                .eq(ExpenseClaim::getId, id)
                .in(ExpenseClaim::getStatus, ExpenseClaimStatus.submittableCodes())
                .set(ExpenseClaim::getStatus, ExpenseClaimStatus.SUBMITTED.code())
                .set(ExpenseClaim::getDeptId, snapshot.getDeptId())
                .set(ExpenseClaim::getTotalAmount, snapshot.getTotalAmount())
                .set(ExpenseClaim::getSubmitTime, submitTime));
    }

    @Override
    public int casMarkTerminal(Long id, ExpenseClaimStatus target, Date finishTime) {
        return claimMapper.update(null, new LambdaUpdateWrapper<ExpenseClaim>()
                .eq(ExpenseClaim::getId, id)
                .eq(ExpenseClaim::getStatus, ExpenseClaimStatus.SUBMITTED.code())
                .set(ExpenseClaim::getStatus, target.code())
                .set(ExpenseClaim::getFinishTime, finishTime));
    }


    private Set<String> enabledExpenseTypes() {
        List<DictDataVo> dict = dictService.findEnabledData(EXPENSE_TYPE_DICT);
        return dict == null ? Set.of()
                : dict.stream().map(DictDataVo::dictValue).collect(Collectors.toSet());
    }

    private java.util.Map<String, String> enabledTypeLabels() {
        List<DictDataVo> dict = dictService.findEnabledData(EXPENSE_TYPE_DICT);
        java.util.Map<String, String> labels = new java.util.HashMap<>();
        if (dict != null) {
            for (DictDataVo data : dict) {
                labels.put(data.dictValue(), data.dictLabel());
            }
        }
        return labels;
    }

    private List<Long> invoiceAttachmentIds(Long invoiceId) {
        List<Long> ids = new ArrayList<>();
        attachmentMapper.selectList(new LambdaQueryWrapper<Attachment>()
                        .eq(Attachment::getBusinessType, ExpenseBusinessTypes.INVOICE_ATTACHMENT)
                        .eq(Attachment::getBusinessId, invoiceId)
                        .eq(Attachment::getStatus, Attachment.ATTACHED))
                .forEach(attachment -> ids.add(attachment.getId()));
        return ids;
    }

    private static String summaryText(Long claimId, Long applicantId, Long deptId, String reason,
                                      BigDecimal total, List<ExpenseClaimItem> items,
                                      java.util.Map<String, String> typeLabels) {
        StringBuilder builder = new StringBuilder();
        builder.append("报销单号：").append(claimId).append('\n');
        builder.append("申请人：").append(applicantId).append('\n');
        builder.append("部门：").append(deptId).append('\n');
        builder.append("事由：").append(reason).append('\n');
        builder.append("合计金额：").append(total.setScale(2, RoundingMode.HALF_UP)).append(" 元\n");
        builder.append("明细条数：").append(items.size()).append('\n');
        for (ExpenseClaimItem item : items) {
            String label = typeLabels.getOrDefault(item.getExpenseType(), item.getExpenseType());
            builder.append("· ")
                    .append(item.getExpenseDate() == null ? "" : item.getExpenseDate().format(DATE))
                    .append(" / ").append(label)
                    .append(" / ").append(item.getAmount().setScale(2, RoundingMode.HALF_UP))
                    .append(" 元");
            if (StringUtils.hasText(item.getDescription())) {
                builder.append(" / ").append(item.getDescription());
            }
            builder.append('\n');
        }
        return builder.toString().trim();
    }
}
