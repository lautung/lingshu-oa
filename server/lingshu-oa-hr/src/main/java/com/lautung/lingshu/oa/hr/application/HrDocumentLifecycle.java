package com.lautung.lingshu.oa.hr.application;

import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.hr.HrApplyStatus;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.process.business.BusinessApprovalStarter;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalStart;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.List;

/**
 * 人事单据生命周期 module（#379，ADR 0075）：形状抄 {@code attendance.application.DocumentLifecycle}
 * （hr 不允许 import attendance，故在本域复制），一张人事单据从草稿到审批终态的共同过程。
 *
 * <p>module 拥有草稿编排（范围校验、可编辑判定、CAS 更新/删除的顺序与文案）、提交编排
 * （领域校验 → 定稿快照 → 状态 CAS → 起审批）、同键重放识别、审批摘要绑定、终态回写仲裁
 * （同值 no-op、异值 201、CAS 0 行重读）、提交的事务边界与冲突重读，以及审批结果到单据
 * 状态的映射。领域差异全部经 {@link HrDocumentAdapter} 交回适配器。
 *
 * <p>与考勤版本的两处语义差异：申请归属不是「本人」，而是「目标员工在发起人的五档数据
 * 范围内」（判定在适配器的 {@code loadScoped}）；发起人固定是当前人事操作员，由调用方传入。
 *
 * <p>提交用程序化事务包住「状态 CAS + 起审批」：唯一索引冲突时该事务已回滚，随后在
 * <em>事务外</em>按提交标识重读——只有同一单据的同一在途提交才返回原审批，其余按 201
 * 命名拒绝。事务边界归 module 自己（{@code REQUIRES_NEW}）：无论调用方有没有事务，
 * 冲突重读都落在新事务里，才看得见对手已提交的审批（ADR 0032/0075）。
 */
@Service
public class HrDocumentLifecycle {

    private final BusinessApprovalStarter approvalStarter;

    private final BusinessApprovalReader approvalReader;

    private final SysUserService userService;

    private final TransactionTemplate transactions;

    public HrDocumentLifecycle(BusinessApprovalStarter approvalStarter,
                               BusinessApprovalReader approvalReader,
                               SysUserService userService,
                               PlatformTransactionManager transactionManager) {
        this.approvalStarter = approvalStarter;
        this.approvalReader = approvalReader;
        this.userService = userService;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 列表筛选的档位校验（缺省不过滤；未知档位 201）。 */
    public void validateStatusFilter(Integer status) {
        if (status != null && HrApplyStatus.fromCode(status) == null) {
            throw new BusinessException(201, "单据状态不合法");
        }
    }

    /** 详情投影 + 最近一条审批摘要绑定（草稿无审批时为 null）。 */
    public <D, S, V> V detail(HrDocumentAdapter<D, S, V> adapter, Long id, DataScope scope) {
        V projection = adapter.detail(id, scope);
        adapter.bindApproval(projection, approvalReader.latestSummary(adapter.businessType(), id));
        return projection;
    }

    /** 新建草稿：插入后按详情投影返回。请求形状与领域校验由调用方/适配器负责。 */
    public <D, S, V> V saveDraft(HrDocumentAdapter<D, S, V> adapter, D draft, DataScope scope) {
        Long id = adapter.insertDraft(draft, scope);
        return detail(adapter, id, scope);
    }

    /** 修改草稿：加载范围内 → 可编辑判定 → CAS 更新（顺序与文案的唯一 owner）。 */
    public <D, S, V> V updateDraft(HrDocumentAdapter<D, S, V> adapter, Long id, D draft,
                                   DataScope scope) {
        HrDocumentSnapshot<D> document = loadScoped(adapter, id, scope);
        requireEditable(adapter, document.status());
        requireCas(adapter.casUpdateDraft(id, draft));
        return detail(adapter, id, scope);
    }

    /** 删除草稿：加载范围内 → 仅草稿可删判定 → CAS 删除。 */
    public <D, S, V> void removeDraft(HrDocumentAdapter<D, S, V> adapter, Long id,
                                      DataScope scope) {
        HrDocumentSnapshot<D> document = loadScoped(adapter, id, scope);
        requireDeletable(adapter, document.status());
        requireCas(adapter.casDeleteDraft(id));
    }

    /**
     * 提交：在 {@code REQUIRES_NEW} 事务内先锁定并重读单据（首条 DB 语句为单据行锁，再锁目标
     * 员工行并按当前范围复核），随后用锁后最新快照做领域校验、状态 CAS 与起审批；唯一索引冲突
     * 在事务回滚后、于事务外重读同一提交标识。同键重放返回原审批，其余 201 命名拒绝，单据保持
     * 提交前状态。
     */
    public <D, S, V> V submit(HrDocumentAdapter<D, S, V> adapter, Long id,
                              String rawIdempotencyKey, Long operatorUserId, DataScope scope) {
        String idempotencyKey = requireIdempotencyKey(rawIdempotencyKey);
        HrDocumentSnapshot<D> document = loadScoped(adapter, id, scope);
        if (document.status() == HrApplyStatus.SUBMITTED) {
            if (approvalReader.inFlightSubmissionProcessId(
                    adapter.businessType(), id, operatorUserId, idempotencyKey) != null) {
                return detail(adapter, id, scope);
            }
            throw new BusinessException(201, "单据已在审批中");
        }
        if (document.status() == null || !document.status().isSubmittable()) {
            throw new BusinessException(201, "单据已通过，不能重新提交");
        }

        SysUser operator = requireOperator(operatorUserId);
        try {
            transactions.executeWithoutResult(status -> {
                HrDocumentSnapshot<D> locked = adapter.lockScopedForSubmit(id, scope);
                if (locked == null) {
                    throw new BusinessException(201, adapter.label() + "不存在");
                }
                if (locked.status() == HrApplyStatus.SUBMITTED) {
                    if (approvalReader.inFlightSubmissionProcessId(
                            adapter.businessType(), id, operatorUserId, idempotencyKey) != null) {
                        return;
                    }
                    throw new BusinessException(201, "单据已在审批中");
                }
                if (locked.status() == null || !locked.status().isSubmittable()) {
                    throw new BusinessException(201, "单据状态已变化，请刷新后重试");
                }
                HrSubmitPlan<S> plan = adapter.prepareSubmit(locked);
                requireCas(adapter.casMarkSubmitted(id, plan.snapshot(), new Date()));
                BusinessApprovalStart command = new BusinessApprovalStart(
                        operator, adapter.businessType(), id, idempotencyKey, plan.summaryText(), List.of());
                approvalStarter.start(command);
            });
        } catch (DuplicateKeyException conflict) {
            // 事务已回滚：单据回到提交前状态。重读同一提交标识必须落在事务外的新事务里，
            // 才能看见唯一索引挡住的那次提交（ADR 0032/0075）。
            if (approvalReader.inFlightSubmissionProcessId(
                    adapter.businessType(), id, operatorUserId, idempotencyKey) != null) {
                return detail(adapter, id, scope);
            }
            throw new BusinessException(201, "提交标识已被使用");
        }
        return detail(adapter, id, scope);
    }

    /**
     * 审批终态回写仲裁：同值 no-op 成功、异值 201 回滚；审批中 → 终态的 CAS 0 行时重读，
     * 后到者若已是同一终态则 no-op。CAS 0 行改用锁定当前读（{@code FOR UPDATE}），避免
     * InnoDB REPEATABLE READ 下普通读仍停在旧 Read View 误报冲突。通过时在 CAS 之后调用
     * 适配器的域副作用，同一事务。
     */
    public <D, S, V> void settle(HrDocumentAdapter<D, S, V> adapter, Long businessId,
                                 BusinessApprovalOutcome outcome) {
        if (businessId == null || outcome == null) {
            throw new BusinessException(201, adapter.label() + "终态回写参数不完整");
        }
        // 事务内首条 DB 查询即锁定读，避免 InnoDB REPEATABLE READ 提前建立读视图（ADR 0031 同族）；
        // 后到者等待行锁释放后读到最新终态，直接进入同值 no-op 或异值冲突。
        HrDocumentSnapshot<D> document = adapter.loadForUpdate(businessId);
        if (document == null) {
            throw new BusinessException(201, adapter.label() + "不存在");
        }
        HrApplyStatus target = terminalStatusOf(outcome);
        if (target == document.status()) {
            return;
        }
        if (document.status() != HrApplyStatus.SUBMITTED) {
            throw new BusinessException(201, adapter.label() + "终态冲突");
        }

        int updated = adapter.casMarkTerminal(businessId, target, new Date());
        if (updated == 0) {
            HrDocumentSnapshot<D> current = adapter.loadForUpdate(businessId);
            if (current != null && current.status() == target) {
                return;
            }
            throw new BusinessException(201, adapter.label() + "终态冲突");
        }
        if (outcome == BusinessApprovalOutcome.APPROVED) {
            adapter.settleApproved(businessId);
        }
    }

    /** 审批结果 → 单据终态的映射唯一 owner（回调不再各写一份 switch）。 */
    private static HrApplyStatus terminalStatusOf(BusinessApprovalOutcome outcome) {
        return switch (outcome) {
            case APPROVED -> HrApplyStatus.APPROVED;
            case REJECTED -> HrApplyStatus.REJECTED;
            case WITHDRAWN -> HrApplyStatus.WITHDRAWN;
        };
    }

    /** 加载范围内单据：不存在或范围外一律「<单据名>不存在」。 */
    private <D, S, V> HrDocumentSnapshot<D> loadScoped(HrDocumentAdapter<D, S, V> adapter,
                                                       Long id, DataScope scope) {
        HrDocumentSnapshot<D> document = id == null ? null : adapter.loadScoped(id, scope);
        if (document == null) {
            throw new BusinessException(201, adapter.label() + "不存在");
        }
        return document;
    }

    private static void requireEditable(HrDocumentAdapter<?, ?, ?> adapter, HrApplyStatus status) {
        if (status == null || !status.isEditable()) {
            throw new BusinessException(201, adapter.label() + "当前状态不能修改");
        }
    }

    private static void requireDeletable(HrDocumentAdapter<?, ?, ?> adapter, HrApplyStatus status) {
        if (status == null || !status.isDeletable()) {
            throw new BusinessException(201, "仅草稿状态的" + adapter.label() + "允许删除");
        }
    }

    private static void requireCas(int updated) {
        if (updated == 0) {
            throw new BusinessException(201, "单据状态已变化，请刷新后重试");
        }
    }

    private static String requireIdempotencyKey(String rawIdempotencyKey) {
        if (rawIdempotencyKey == null || rawIdempotencyKey.trim().isEmpty()) {
            throw new BusinessException(201, "提交标识不能为空");
        }
        // 长度上限由 BusinessApprovalStarter 校验（W1 端口唯一 owner）；超长在发起时
        // 201 回滚整笔提交，单据保持草稿。
        return rawIdempotencyKey.trim();
    }

    /** 发起人（人事操作员）回查；姓名缺失回退用户名。 */
    private SysUser requireOperator(Long operatorUserId) {
        SysUser operator = operatorUserId == null ? null : userService.getById(operatorUserId);
        if (operator == null) {
            throw new BusinessException(201, "发起人不存在");
        }
        if (!StringUtils.hasText(operator.getName())) {
            operator.setName(operator.getUsername());
        }
        return operator;
    }
}
