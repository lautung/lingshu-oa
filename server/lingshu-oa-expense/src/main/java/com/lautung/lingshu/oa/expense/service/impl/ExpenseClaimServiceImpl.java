package com.lautung.lingshu.oa.expense.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.expense.application.ExpenseClaimSubmitter;
import com.lautung.lingshu.oa.expense.application.ExpenseDocumentLifecycle;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimItemRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseClaimRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseInvoiceRepository;
import com.lautung.lingshu.oa.expense.repository.ExpenseUserRepository;
import com.lautung.lingshu.oa.expense.service.ExpenseClaimService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimItem;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimStatus;
import com.lautung.lingshu.oa.model.expense.ExpenseInvoice;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.process.attachment.AttachmentView;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.vo.expense.ExpenseAttachmentVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimItemRequest;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimItemVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimSaveRequest;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimUpdateRequest;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseInvoiceRequest;
import com.lautung.lingshu.oa.vo.expense.ExpenseInvoiceVo;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import com.lautung.lingshu.oa.vo.system.DictDataVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 我的报销单实现（#384，ADR 0072）：三表 CRUD、字典费用类型与服务端重算校验、发票同单
 * 归属、草稿级联清理与本人审批摘要装配。
 *
 * <p>金额真相是明细之和：{@code totalAmount} 一律按本次提交的明细重算，从不读客户端值。
 * 费用类型取 dict 的 `expense_type` 启用值（ADR 0072 让 expense 依赖 dict）；接口形状是
 * 「请求内发票下标」而不是发票 id，避免客户端伪造他单发票 id（服务端据下标映射真实 id）。
 * 仅草稿可删：删除时连带软删明细/发票与其 `expense.invoice` 业务附件，附件对象按引用计数
 * 在事务提交后物理删。
 */
@Service
public class ExpenseClaimServiceImpl implements ExpenseClaimService {

    private static final String EXPENSE_TYPE_DICT = "expense_type";
    private static final int MAX_ITEMS = 50;
    private static final int MAX_INVOICES = 50;
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999.99");

    private final ExpenseClaimRepository claimRepository;

    private final ExpenseClaimItemRepository itemRepository;

    private final ExpenseInvoiceRepository invoiceRepository;

    private final ExpenseUserRepository userRepository;

    private final SysDictService dictService;

    private final BusinessApprovalReader approvalReader;

    private final AttachmentService attachmentService;

    private final ExpenseDocumentLifecycle lifecycle;

    private final ExpenseClaimSubmitter submitter;

    private final TransactionTemplate transactions;

    public ExpenseClaimServiceImpl(ExpenseClaimRepository claimRepository,
                                   ExpenseClaimItemRepository itemRepository,
                                   ExpenseInvoiceRepository invoiceRepository,
                                   ExpenseUserRepository userRepository,
                                   SysDictService dictService,
                                   BusinessApprovalReader approvalReader,
                                   AttachmentService attachmentService,
                                   ExpenseDocumentLifecycle lifecycle,
                                   ExpenseClaimSubmitter submitter,
                                   PlatformTransactionManager transactionManager) {
        this.claimRepository = claimRepository;
        this.itemRepository = itemRepository;
        this.invoiceRepository = invoiceRepository;
        this.userRepository = userRepository;
        this.dictService = dictService;
        this.approvalReader = approvalReader;
        this.attachmentService = attachmentService;
        this.lifecycle = lifecycle;
        this.submitter = submitter;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Override
    public ExpenseClaimVo submit(Long applicantId, Long id, String idempotencyKey) {
        lifecycle.submit(submitter, applicantId, id, idempotencyKey);
        return detail(applicantId, id);
    }

    @Override
    public IPage<ExpenseClaimVo> page(Page<ExpenseClaimVo> page, Long applicantId,
                                     ExpenseClaimQueryVo query) {
        requireStatusFilter(query);
        IPage<ExpenseClaimVo> result = claimRepository.pageMyClaims(page, applicantId, query);
        List<Long> claimIds = result.getRecords().stream()
                .map(ExpenseClaimVo::getId)
                .toList();
        // 列表只补发票合计与条数（不展开明细与附件，避免 N+1 大载荷）；发票合计一次批量取回（#504）。
        Map<Long, List<ExpenseInvoice>> invoicesByClaim = invoiceRepository.listByClaimIds(claimIds);
        for (ExpenseClaimVo row : result.getRecords()) {
            row.setInvoiceTotal(sumInvoiceAmounts(
                    invoicesByClaim.getOrDefault(row.getId(), List.of())));
        }
        return result;
    }

    @Override
    public ExpenseClaimVo detail(Long applicantId, Long id) {
        ExpenseClaim claim = requireOwn(applicantId, id);
        return assemble(claim);
    }

    @Override
    public ExpenseClaimVo saveDraft(Long applicantId, ExpenseClaimSaveRequest request) {
        // 校验（含字典读）留在事务外（#503）：畸形载荷不开写事务、不占连接。
        ValidatedDraft draft = validate(request);
        Long deptId = requireDept(applicantId);
        Long claimId = transactions.execute(status -> {
            ExpenseClaim claim = new ExpenseClaim();
            claim.setApplicantId(applicantId);
            claim.setDeptId(deptId);
            claim.setReason(draft.reason());
            claim.setTotalAmount(draft.totalAmount());
            claim.setStatus(ExpenseClaimStatus.DRAFT.code());
            claim.setPayStatus(0);
            claimRepository.save(claim);

            List<ExpenseInvoice> savedInvoices = persistInvoices(claim.getId(), draft.invoices());
            persistItems(claim.getId(), draft.items(), savedInvoices);
            return claim.getId();
        });
        return detail(applicantId, claimId);
    }

    @Override
    public ExpenseClaimVo updateDraft(Long applicantId, ExpenseClaimUpdateRequest request) {
        // 畸形载荷先校验（含字典读）在事务外（#503），不先占用单头行锁。
        ValidatedDraft draft = validate(request);
        transactions.executeWithoutResult(status -> {
            // 首条 DB 语句就是单头行锁（#398，CODING_STANDARDS「获锁前无非锁读」）：先 requireOwn
            // 普通读会提前定格 InnoDB REPEATABLE READ 的读视图，随后 itemsOf/invoicesOf 读旧快照，
            // 并发两次改草稿时后者漏删前者新建的明细，合计与统计明细之和永久不一致。
            ExpenseClaim claim = requireOwnForUpdate(applicantId, request.getId());
            requireEditable(claim);
            // 重提前允许改部门快照：编辑草稿时按当前部门刷新（提交时还会再刷一次，#385）。
            Long deptId = requireDept(applicantId);

            int updated = claimRepository.updateDraft(claim.getId(), applicantId,
                    draft.reason(), draft.totalAmount(), deptId);
            if (updated == 0) {
                throw new BusinessException(201, "单据状态已变化，请刷新后重试");
            }

            // 明细全量替换；发票按 id 增量合并（保留的发票行不动，附件随之保留——附件挂在发票行上，
            // 整表重建会让「改了明细再重提」丢掉已上传的发票文件）。
            itemRepository.detachFromInvoices(claim.getId());
            for (ExpenseClaimItem item : itemsOf(claim.getId())) {
                itemRepository.removeById(item.getId());
            }

            List<ExpenseInvoice> savedInvoices = persistInvoices(claim.getId(), draft.invoices());
            persistItems(claim.getId(), draft.items(), savedInvoices);
        });
        return detail(applicantId, request.getId());
    }

    @Override
    @Transactional
    public void removeDraft(Long applicantId, Long id) {
        // 首条 DB 语句即单头行锁（#398）：与 updateDraft/submit 串行，锁后状态才算数。
        ExpenseClaim claim = requireOwnForUpdate(applicantId, id);
        ExpenseClaimStatus status = ExpenseClaimStatus.fromCode(claim.getStatus());
        if (status == null || !status.isDeletable()) {
            throw new BusinessException(201, "仅草稿状态的报销单允许删除");
        }
        // 前提「仍是草稿 + 仍是本人」已由行锁 + 上方判定保证；CAS 删除同时兜住软删语义：
        // 走 delete(wrapper) 而不是 deleteById——@TableLogic 会带 is_deleted = 0 条件，
        // 返回值 0 就是「状态已被并发改掉」。
        int deleted = claimRepository.deleteDraft(id, applicantId, ExpenseClaimStatus.DRAFT);
        if (deleted == 0) {
            throw new BusinessException(201, "单据状态已变化，请刷新后重试");
        }
        // 连带软删：附件行（发票文件）先收集再软删元数据，对象在提交后按引用计数物理删。
        for (ExpenseInvoice invoice : invoicesOf(id)) {
            attachmentService.softDeleteBusinessAttachments(
                    ExpenseBusinessTypes.INVOICE_ATTACHMENT, invoice.getId());
        }
        itemRepository.detachFromInvoices(id);
        for (ExpenseClaimItem item : itemsOf(id)) {
            itemRepository.removeById(item.getId());
        }
        for (ExpenseInvoice invoice : invoicesOf(id)) {
            invoiceRepository.removeById(invoice.getId());
        }
    }

    // ------------------------------------------------------------------
    // 校验与写
    // ------------------------------------------------------------------

    private ValidatedDraft validate(ExpenseClaimSaveRequest request) {
        if (request == null || request.getItems() == null || request.getItems().isEmpty()) {
            throw new BusinessException(201, "至少需要一条费用明细");
        }
        if (request.getItems().size() > MAX_ITEMS) {
            throw new BusinessException(201, "费用明细不能超过 " + MAX_ITEMS + " 条");
        }
        Set<String> enabledTypes = enabledExpenseTypes();
        LocalDate today = LocalDate.now();
        List<ExpenseClaimItemRequest> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (ExpenseClaimItemRequest item : request.getItems()) {
            if (item == null || item.getExpenseDate() == null) {
                throw new BusinessException(201, "费用发生日期不能为空");
            }
            if (item.getExpenseDate().isAfter(today)) {
                throw new BusinessException(201, "费用发生日期不能晚于今天");
            }
            String type = item.getExpenseType() == null ? null : item.getExpenseType().trim();
            if (type == null || !enabledTypes.contains(type)) {
                throw new BusinessException(201, "费用类型不合法");
            }
            BigDecimal amount = item.getAmount();
            if (amount == null || amount.signum() <= 0) {
                throw new BusinessException(201, "费用金额必须大于 0");
            }
            // 与 DTO BoundedAmount 同顺序：超上限优先于小数位，保证任意超上限金额只报「超出上限」。
            if (amount.compareTo(MAX_AMOUNT) > 0) {
                throw new BusinessException(201, "费用金额超出上限");
            }
            if (amount.scale() > 2) {
                throw new BusinessException(201, "费用金额最多两位小数");
            }
            if (item.getDescription() != null && item.getDescription().length() > 255) {
                throw new BusinessException(201, "费用说明不能超过 255 个字符");
            }
            if (item.getInvoiceRef() != null) {
                int invoiceCount = request.getInvoices() == null ? 0 : request.getInvoices().size();
                if (item.getInvoiceRef() < 0 || item.getInvoiceRef() >= invoiceCount) {
                    throw new BusinessException(201, "费用明细引用的发票不合法");
                }
            }
            total = total.add(amount);
            items.add(item);
        }
        if (total.compareTo(MAX_AMOUNT) > 0) {
            throw new BusinessException(201, "报销合计超出上限");
        }
        List<ExpenseInvoiceRequest> invoices = request.getInvoices() == null
                ? List.of() : request.getInvoices();
        if (invoices.size() > MAX_INVOICES) {
            // DTO 的 @Size 是静态形状门，这里再兜一层（#398）：validate 也被内部调用方复用。
            throw new BusinessException(201, "发票不能超过 " + MAX_INVOICES + " 条");
        }
        for (ExpenseInvoiceRequest invoice : invoices) {
            if (invoice == null) {
                throw new BusinessException(201, "发票信息无效");
            }
            // 列宽 64：按原始长度与 DTO @Size 同口径（trim 后落库，但空白填充不放松上限）。
            if (invoice.getInvoiceNo() != null && invoice.getInvoiceNo().length() > 64) {
                throw new BusinessException(201, "发票号不能超过 64 个字符");
            }
            if (invoice.getInvoiceCode() != null && invoice.getInvoiceCode().length() > 64) {
                throw new BusinessException(201, "发票代码不能超过 64 个字符");
            }
            if (invoice.getAmount() != null) {
                if (invoice.getAmount().signum() < 0) {
                    throw new BusinessException(201, "发票金额不能为负数");
                }
                // 与 DTO BoundedAmount 同顺序：超上限优先于小数位。
                if (invoice.getAmount().compareTo(MAX_AMOUNT) > 0) {
                    throw new BusinessException(201, "发票金额超出上限");
                }
                if (invoice.getAmount().scale() > 2) {
                    throw new BusinessException(201, "发票金额最多两位小数");
                }
            }
            if (invoice.getRemark() != null && invoice.getRemark().length() > 255) {
                throw new BusinessException(201, "发票备注不能超过 255 个字符");
            }
        }
        if (request.getReason() != null && request.getReason().length() > 255) {
            throw new BusinessException(201, "事由不能超过 255 个字符");
        }
        String reason = request.getReason() == null ? null : request.getReason().trim();
        return new ValidatedDraft(reason == null || reason.isEmpty() ? null : reason, total, items, invoices);
    }

    private Set<String> enabledExpenseTypes() {
        List<DictDataVo> dict = dictService.findEnabledData(EXPENSE_TYPE_DICT);
        return dict == null ? Set.of()
                : dict.stream().map(DictDataVo::dictValue).collect(Collectors.toCollection(HashSet::new));
    }

    /**
     * 写本次请求的发票，返回落库后的行（按请求顺序，下标与 invoiceRef 对齐）。
     *
     * <p>按 id 增量合并（ADR 0072）：请求里带 id 且属于本单的行走更新并保留原行——附件挂在
     * 发票行上，整表重建会让「改明细再重提」丢掉已上传的发票文件；未在请求里出现的旧行才软删，
     * 其业务附件一并软删（对象提交后按引用计数清理）。
     */
    private List<ExpenseInvoice> persistInvoices(Long claimId, List<ExpenseInvoiceRequest> requests) {
        Map<Long, ExpenseInvoice> existing = new HashMap<>();
        for (ExpenseInvoice invoice : invoicesOf(claimId)) {
            existing.put(invoice.getId(), invoice);
        }
        List<ExpenseInvoice> saved = new ArrayList<>();
        Set<Long> keptIds = new HashSet<>();
        int sortNo = 0;
        for (ExpenseInvoiceRequest request : requests) {
            ExpenseInvoice invoice = request.getId() != null ? existing.get(request.getId()) : null;
            if (invoice == null) {
                invoice = new ExpenseInvoice();
                invoice.setClaimId(claimId);
            } else {
                keptIds.add(invoice.getId());
            }
            invoice.setInvoiceNo(trimToNull(request.getInvoiceNo()));
            invoice.setInvoiceCode(trimToNull(request.getInvoiceCode()));
            invoice.setAmount(request.getAmount());
            invoice.setInvoiceDate(request.getInvoiceDate());
            invoice.setRemark(trimToNull(request.getRemark()));
            invoice.setSortNo(sortNo++);
            if (invoice.getId() == null) {
                invoiceRepository.save(invoice);
            } else {
                // 显式覆盖更新（#503）：updateById 默认跳过 null 字段，清空可空列会失效。
                invoiceRepository.updateFields(invoice);
            }
            saved.add(invoice);
        }
        for (Map.Entry<Long, ExpenseInvoice> entry : existing.entrySet()) {
            if (keptIds.contains(entry.getKey())) {
                continue;
            }
            attachmentService.softDeleteBusinessAttachments(
                    ExpenseBusinessTypes.INVOICE_ATTACHMENT, entry.getKey());
            invoiceRepository.removeById(entry.getKey());
        }
        return saved;
    }

    private void persistItems(Long claimId, List<ExpenseClaimItemRequest> requests,
                              List<ExpenseInvoice> invoices) {
        int sortNo = 0;
        for (ExpenseClaimItemRequest request : requests) {
            ExpenseClaimItem item = new ExpenseClaimItem();
            item.setClaimId(claimId);
            item.setExpenseDate(request.getExpenseDate());
            item.setExpenseType(request.getExpenseType().trim());
            item.setAmount(request.getAmount());
            item.setDescription(trimToNull(request.getDescription()));
            if (request.getInvoiceRef() != null && invoices != null) {
                item.setInvoiceId(invoices.get(request.getInvoiceRef()).getId());
            }
            item.setSortNo(sortNo++);
            itemRepository.save(item);
        }
    }

    // ------------------------------------------------------------------
    // 读与装配
    // ------------------------------------------------------------------

    private ExpenseClaim requireOwn(Long applicantId, Long id) {
        if (id == null) {
            throw new BusinessException(201, "报销单不存在");
        }
        ExpenseClaim claim = claimRepository.getById(id);
        if (claim == null || !applicantId.equals(claim.getApplicantId())) {
            throw new BusinessException(201, "报销单不存在");
        }
        return claim;
    }

    /** 本人单据的锁定读（#398）：写路径的事务内首条 DB 语句，锁后重读即最新状态。 */
    private ExpenseClaim requireOwnForUpdate(Long applicantId, Long id) {
        if (id == null) {
            throw new BusinessException(201, "报销单不存在");
        }
        ExpenseClaim claim = claimRepository.lockByIdForUpdate(id).orElse(null);
        if (claim == null || !applicantId.equals(claim.getApplicantId())) {
            throw new BusinessException(201, "报销单不存在");
        }
        return claim;
    }

    private ExpenseClaimStatus requireEditable(ExpenseClaim claim) {
        ExpenseClaimStatus status = ExpenseClaimStatus.fromCode(claim.getStatus());
        if (status == null || !status.isEditable()) {
            throw new BusinessException(201, "报销单当前状态不能修改");
        }
        return status;
    }

    private Long requireDept(Long applicantId) {
        Long deptId = userRepository.findDeptId(applicantId);
        if (deptId == null) {
            throw new BusinessException(201, "申请人没有所属部门，不能保存报销单");
        }
        return deptId;
    }

    private static void requireStatusFilter(ExpenseClaimQueryVo query) {
        if (query != null && query.getStatus() != null
                && ExpenseClaimStatus.fromCode(query.getStatus()) == null) {
            throw new BusinessException(201, "单据状态不合法");
        }
    }

    private ExpenseClaimVo assemble(ExpenseClaim claim) {
        ExpenseClaimVo vo = new ExpenseClaimVo();
        vo.setId(claim.getId());
        vo.setApplicantId(claim.getApplicantId());
        vo.setDeptId(claim.getDeptId());
        vo.setReason(claim.getReason());
        vo.setTotalAmount(claim.getTotalAmount());
        vo.setStatus(claim.getStatus());
        vo.setSubmitTime(claim.getSubmitTime());
        vo.setFinishTime(claim.getFinishTime());
        vo.setPayStatus(claim.getPayStatus());
        vo.setPaidTime(claim.getPaidTime());
        vo.setPaidBy(claim.getPaidBy());
        vo.setCreateTime(claim.getCreateTime());
        vo.setUpdateTime(claim.getUpdateTime());

        Map<String, String> typeLabels = expenseTypeLabels();
        vo.setItems(itemsOf(claim.getId()).stream()
                .map(item -> toItemVo(item, typeLabels))
                .collect(Collectors.toList()));

        List<ExpenseInvoice> invoices = invoicesOf(claim.getId());
        // 发票附件一次批量读回（#504，低 228-1），不再逐张发票查库。
        Map<Long, List<AttachmentView>> attachmentsByInvoice = attachmentService
                .listAttachedBusinessViews(ExpenseBusinessTypes.INVOICE_ATTACHMENT,
                        invoices.stream().map(ExpenseInvoice::getId).toList());
        vo.setInvoices(invoices.stream()
                .map(invoice -> toInvoiceVo(invoice,
                        attachmentsByInvoice.getOrDefault(invoice.getId(), List.of())))
                .collect(Collectors.toList()));
        vo.setInvoiceTotal(sumInvoiceAmounts(invoices));

        vo.setLatestApproval(approvalReader.latestSummary(ExpenseBusinessTypes.CLAIM, claim.getId()));
        vo.setApprovalHistory(historyOf(claim.getId()));
        return vo;
    }

    private ExpenseClaimItemVo toItemVo(ExpenseClaimItem item, Map<String, String> typeLabels) {
        ExpenseClaimItemVo vo = new ExpenseClaimItemVo();
        vo.setId(item.getId());
        vo.setExpenseDate(item.getExpenseDate());
        vo.setExpenseType(item.getExpenseType());
        vo.setExpenseTypeLabel(typeLabels.getOrDefault(item.getExpenseType(), item.getExpenseType()));
        vo.setAmount(item.getAmount());
        vo.setDescription(item.getDescription());
        vo.setInvoiceId(item.getInvoiceId());
        vo.setSortNo(item.getSortNo());
        return vo;
    }

    private ExpenseInvoiceVo toInvoiceVo(ExpenseInvoice invoice, List<AttachmentView> attachmentViews) {
        ExpenseInvoiceVo vo = new ExpenseInvoiceVo();
        vo.setId(invoice.getId());
        vo.setInvoiceNo(invoice.getInvoiceNo());
        vo.setInvoiceCode(invoice.getInvoiceCode());
        vo.setAmount(invoice.getAmount());
        vo.setInvoiceDate(invoice.getInvoiceDate());
        vo.setRemark(invoice.getRemark());
        vo.setSortNo(invoice.getSortNo());
        // 发票附件（#384）：详情装配是「已确认本人单据」之后的读，走 {@code AttachmentService}
        // 的业务读缝取 {@code ATTACHED} 行，不再直接注入 process 内部的 {@code AttachmentMapper}
        // （模块边界：报销只该依赖 process 的端口，不该依赖它的 Mapper）。
        vo.setAttachments(toAttachmentVos(attachmentViews));
        return vo;
    }

    private List<ExpenseAttachmentVo> toAttachmentVos(List<AttachmentView> attachmentViews) {
        List<ExpenseAttachmentVo> result = new ArrayList<>();
        for (AttachmentView row : attachmentViews) {
            ExpenseAttachmentVo vo = new ExpenseAttachmentVo();
            vo.setId(row.id());
            vo.setFileName(row.fileName());
            vo.setContentType(row.contentType());
            vo.setSizeBytes(row.sizeBytes());
            vo.setCreateTime(row.createTime());
            result.add(vo);
        }
        return result;
    }

    private Map<String, String> expenseTypeLabels() {
        List<DictDataVo> dict = dictService.findEnabledData(EXPENSE_TYPE_DICT);
        Map<String, String> labels = new HashMap<>();
        if (dict != null) {
            for (DictDataVo data : dict) {
                labels.put(data.dictValue(), data.dictLabel());
            }
        }
        return labels;
    }

    private List<ExpenseClaimItem> itemsOf(Long claimId) {
        return itemRepository.listByClaimId(claimId);
    }

    private List<ExpenseInvoice> invoicesOf(Long claimId) {
        return invoiceRepository.listByClaimId(claimId);
    }

    private List<BusinessApprovalSummary> historyOf(Long claimId) {
        // 同一业务键的全部审批（#384/#385）：单据被拒绝/撤回后重提会产生多条审批，
        // 详情按最近在前列出，供「审批历史 + 只读链接」渲染。
        return approvalReader.historySummary(ExpenseBusinessTypes.CLAIM, claimId);
    }

    private static BigDecimal sumInvoiceAmounts(List<ExpenseInvoice> invoices) {
        BigDecimal total = BigDecimal.ZERO;
        for (ExpenseInvoice invoice : invoices) {
            if (invoice.getAmount() != null) {
                total = total.add(invoice.getAmount());
            }
        }
        return total;
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record ValidatedDraft(String reason, BigDecimal totalAmount,
                                  List<ExpenseClaimItemRequest> items,
                                  List<ExpenseInvoiceRequest> invoices) {
    }
}
