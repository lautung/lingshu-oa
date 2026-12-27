package com.lautung.lingshu.oa.hr.application;

import com.lautung.lingshu.oa.auth.service.SysDeptService;
import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.repository.HrEmployeeChangeRepository;
import com.lautung.lingshu.oa.hr.repository.HrEmployeeRepository;
import com.lautung.lingshu.oa.hr.repository.HrTransferRepository;
import com.lautung.lingshu.oa.hr.service.HrEmployeeScopeGuard;
import com.lautung.lingshu.oa.model.hr.HrApplyStatus;
import com.lautung.lingshu.oa.model.hr.HrBusinessTypes;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.model.hr.HrEmployeeChange;
import com.lautung.lingshu.oa.model.hr.HrTransfer;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.vo.hr.HrTransferVo;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import org.springframework.stereotype.Component;

import java.util.Date;

/**
 * 调岗单适配器（#379，ADR 0071 §调岗单）：生命周期 module 的调岗领域差异唯一落点。
 *
 * <p>提交前校验（在职员工、新部门/岗位存在且启用、同员工无在途调岗单）、提交快照
 * （员工部门与账号快照）、审批摘要文案、终态回写（档案部门/岗位 + auth 组织镜像 +
 * 调岗异动行）与 VO 投影都在这里；草稿 CAS、提交序列、同键重放与终态仲裁在
 * {@link HrDocumentLifecycle}。
 */
@Component
public class HrTransferDocumentAdapter
        implements HrDocumentAdapter<HrTransfer, HrTransferDocumentAdapter.TransferSnapshot,
        HrTransferVo> {

    private final HrTransferRepository transferRepository;

    private final HrEmployeeRepository employeeRepository;

    private final HrEmployeeChangeRepository changeRepository;

    private final SysDeptService sysDeptService;

    private final SysPostService sysPostService;

    private final SysUserService sysUserService;

    private final BusinessApprovalReader approvalReader;

    private final HrEmployeeScopeGuard scopeGuard;

    public HrTransferDocumentAdapter(HrTransferRepository transferRepository,
                                     HrEmployeeRepository employeeRepository,
                                     HrEmployeeChangeRepository changeRepository,
                                     SysDeptService sysDeptService,
                                     SysPostService sysPostService,
                                     SysUserService sysUserService,
                                     BusinessApprovalReader approvalReader,
                                     HrEmployeeScopeGuard scopeGuard) {
        this.transferRepository = transferRepository;
        this.employeeRepository = employeeRepository;
        this.changeRepository = changeRepository;
        this.sysDeptService = sysDeptService;
        this.sysPostService = sysPostService;
        this.sysUserService = sysUserService;
        this.approvalReader = approvalReader;
        this.scopeGuard = scopeGuard;
    }

    @Override
    public String businessType() {
        return HrBusinessTypes.TRANSFER;
    }

    @Override
    public String label() {
        return "调岗单";
    }

    @Override
    public HrDocumentSnapshot<HrTransfer> load(Long id) {
        HrTransfer transfer = id == null ? null : transferRepository.getById(id);
        if (transfer == null) {
            return null;
        }
        return new HrDocumentSnapshot<>(transfer, transfer.getId(),
                HrApplyStatus.fromCode(transfer.getStatus()));
    }

    @Override
    public HrDocumentSnapshot<HrTransfer> loadForUpdate(Long id) {
        HrTransfer transfer = transferRepository.findByIdForUpdate(id);
        if (transfer == null) {
            return null;
        }
        return new HrDocumentSnapshot<>(transfer, transfer.getId(),
                HrApplyStatus.fromCode(transfer.getStatus()));
    }

    @Override
    public HrDocumentSnapshot<HrTransfer> loadScoped(Long id, DataScope scope) {
        HrTransferVo row = id == null ? null : transferRepository.findScopedDetail(id, scope);
        if (row == null) {
            return null;
        }
        HrTransfer transfer = transferRepository.getById(row.getId());
        if (transfer == null) {
            return null;
        }
        return new HrDocumentSnapshot<>(transfer, transfer.getId(),
                HrApplyStatus.fromCode(transfer.getStatus()));
    }

    @Override
    public Long insertDraft(HrTransfer draft, DataScope scope) {
        HrEmployee employee = lockScopedEmployee(draft.getEmployeeId(), scope);
        requireNoInFlight(employee.getId(), null, "该员工已有在途调岗单，不能再建新的调岗单");
        // dept_id 是 NOT NULL 的快照列：草稿先取员工当前值，提交时再刷新一次。
        draft.setDeptId(employee.getDeptId());
        draft.setUserId(employee.getUserId());
        draft.setStatus(HrApplyStatus.DRAFT.code());
        transferRepository.save(draft);
        return draft.getId();
    }

    /**
     * 行锁读档案并核对数据范围：与删除员工串行化，避免并发删除留下孤儿调岗单。
     * {@code SELECT ... FOR UPDATE} 必须是事务内第一条 DB 查询（CODING_STANDARDS「并发与事务」），
     * 先锁再按范围读，InnoDB REPEATABLE READ 下才不会沿用获锁前建立的旧读视图。
     */
    private HrEmployee lockScopedEmployee(Long employeeId, DataScope scope) {
        HrEmployee locked = employeeId == null ? null : employeeRepository.findByIdForUpdate(employeeId);
        if (locked == null) {
            throw new BusinessException(201, "员工档案不存在");
        }
        scopeGuard.require(employeeId, scope);
        return locked;
    }

    @Override
    public int casUpdateDraft(Long id, HrTransfer draft) {
        return transferRepository.casUpdateDraft(id, draft);
    }

    @Override
    public int casDeleteDraft(Long id) {
        return transferRepository.casDeleteDraft(id);
    }

    @Override
    public HrDocumentSnapshot<HrTransfer> lockScopedForSubmit(Long id, DataScope scope) {
        // 首条 DB 语句必须是单据行锁（锁序 hr_transfer → hr_employee，与 settle 一致）：
        // 先普通读会让 InnoDB REPEATABLE READ 提前建立旧读视图，并发改稿仍被旧快照绕过。
        HrTransfer transfer = transferRepository.findByIdForUpdate(id);
        if (transfer == null) {
            return null;
        }
        HrEmployee employee = transfer.getEmployeeId() == null ? null
                : employeeRepository.findByIdForUpdate(transfer.getEmployeeId());
        if (!scopeGuard.visible(employee, scope)) {
            return null;
        }
        return new HrDocumentSnapshot<>(transfer, transfer.getId(),
                HrApplyStatus.fromCode(transfer.getStatus()));
    }

    /**
     * 提交前定稿：在职员工 → 新部门存在且启用 → 新岗位存在且启用 → 同员工无另一张在途调岗单 →
     * 快照员工当前部门与账号（拒绝/撤回重提时刷新快照）。
     */
    @Override
    public HrSubmitPlan<TransferSnapshot> prepareSubmit(HrDocumentSnapshot<HrTransfer> document) {
        HrTransfer transfer = document.document();
        HrEmployee employee = HrApplyTexts.requireActiveEmployee(
                employeeRepository, transfer.getEmployeeId(), "仅在在职员工上发起调岗单");
        SysDept newDept = requireEnabledDept(transfer.getNewDeptId());
        SysPost newPost = requireEnabledPost(transfer.getNewPostId());
        requireNoInFlight(employee.getId(), document.id(), "该员工已有在途调岗单，不能重复提交");

        TransferSnapshot snapshot = new TransferSnapshot(employee.getDeptId(), employee.getUserId());
        String summary = employee.getName() + "（" + employee.getEmployeeNo() + "）调岗至 "
                + newDept.getName() + " / " + newPost.getName() + "，"
                + transfer.getEffectiveDate() + " 生效";
        return new HrSubmitPlan<>(snapshot, summary);
    }

    @Override
    public int casMarkSubmitted(Long id, TransferSnapshot snapshot, Date submitTime) {
        return transferRepository.casMarkSubmitted(
                id, snapshot.deptId(), snapshot.userId(), submitTime);
    }

    @Override
    public int casMarkTerminal(Long id, HrApplyStatus target, Date finishTime) {
        return transferRepository.casMarkTerminal(id, target, finishTime);
    }

    /**
     * 通过回写（与终态同一事务）：档案部门/岗位 → auth 组织镜像（账号部门 + 单值主岗位）→
     * 调岗异动行（变更前后快照、来源单据、操作人、原因）。
     */
    @Override
    public void settleApproved(Long id) {
        HrTransfer transfer = transferRepository.getById(id);
        if (transfer == null) {
            throw new BusinessException(201, "调岗单不存在");
        }
        HrEmployee employee = HrApplyTexts.lockActiveEmployee(
                employeeRepository, transfer.getEmployeeId(), "员工已离职，调岗单不能再通过生效");
        Long oldDeptId = employee.getDeptId();
        Long oldPostId = employee.getPostId();

        employeeRepository.updateOrganization(
                employee.getId(), transfer.getNewDeptId(), transfer.getNewPostId(), new Date());
        if (employee.getUserId() != null) {
            sysUserService.syncUserOrganizationFromArchive(
                    employee.getUserId(), transfer.getNewDeptId(), transfer.getNewPostId());
        }

        HrEmployeeChange change = new HrEmployeeChange();
        change.setEmployeeId(employee.getId());
        // 本人列取提交时的账号快照（casMarkSubmitted 落的 transfer.user_id），与离职异动同一口径：
        // 提交后改绑账号不该让异动行的数据范围归属漂移。
        change.setUserId(transfer.getUserId());
        change.setChangeType(HrEmployeeChange.TYPE_TRANSFER);
        change.setOldDeptId(oldDeptId);
        change.setDeptId(transfer.getNewDeptId());
        change.setOldPostId(oldPostId);
        change.setPostId(transfer.getNewPostId());
        change.setEffectiveDate(transfer.getEffectiveDate());
        change.setBusinessType(HrBusinessTypes.TRANSFER);
        change.setBusinessId(transfer.getId());
        change.setOperatorUserId(HrApplyTexts.operatorOf(
                approvalReader, HrBusinessTypes.TRANSFER, transfer.getId()));
        change.setReason(transfer.getReason());
        changeRepository.save(change);
    }

    @Override
    public HrTransferVo detail(Long id, DataScope scope) {
        HrTransferVo vo = id == null ? null : transferRepository.findScopedDetail(id, scope);
        if (vo == null) {
            throw new BusinessException(201, "调岗单不存在");
        }
        return vo;
    }

    @Override
    public void bindApproval(HrTransferVo projection, BusinessApprovalSummary summary) {
        projection.setApproval(summary);
    }

    private SysDept requireEnabledDept(Long deptId) {
        SysDept dept = deptId == null ? null : sysDeptService.getById(deptId);
        if (dept == null) {
            throw new BusinessException(201, "新部门不存在");
        }
        if (dept.getStatus() == null || dept.getStatus() != 1) {
            throw new BusinessException(201, "新部门已停用");
        }
        return dept;
    }

    private SysPost requireEnabledPost(Long postId) {
        SysPost post = postId == null ? null : sysPostService.getById(postId);
        if (post == null) {
            throw new BusinessException(201, "新岗位不存在");
        }
        if (post.getStatus() == null || post.getStatus() != 1) {
            throw new BusinessException(201, "新岗位已停用");
        }
        return post;
    }

    /** 同员工同类型的在途防重：{@code status=1} 的另一张单存在即拒绝（新建与重提都挡）。 */
    private void requireNoInFlight(Long employeeId, Long selfId, String message) {
        if (transferRepository.existsInFlightExcluding(employeeId, selfId)) {
            throw new BusinessException(201, message);
        }
    }

    /** 提交快照：员工提交时的部门与账号（数据范围列与「本人」列取快照）。 */
    public record TransferSnapshot(Long deptId, Long userId) {
    }
}
