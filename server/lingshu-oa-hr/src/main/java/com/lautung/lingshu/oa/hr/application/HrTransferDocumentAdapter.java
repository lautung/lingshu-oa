package com.lautung.lingshu.oa.hr.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.lautung.lingshu.oa.auth.service.SysDeptService;
import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.mapper.HrEmployeeChangeMapper;
import com.lautung.lingshu.oa.hr.mapper.HrEmployeeMapper;
import com.lautung.lingshu.oa.hr.mapper.HrTransferMapper;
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

import java.time.LocalDate;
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

    private static final int CONTRACT_EXPIRING_DAYS = 30;

    private final HrTransferMapper transferMapper;

    private final HrEmployeeMapper employeeMapper;

    private final HrEmployeeChangeMapper changeMapper;

    private final SysDeptService sysDeptService;

    private final SysPostService sysPostService;

    private final SysUserService sysUserService;

    private final BusinessApprovalReader approvalReader;

    public HrTransferDocumentAdapter(HrTransferMapper transferMapper,
                                     HrEmployeeMapper employeeMapper,
                                     HrEmployeeChangeMapper changeMapper,
                                     SysDeptService sysDeptService,
                                     SysPostService sysPostService,
                                     SysUserService sysUserService,
                                     BusinessApprovalReader approvalReader) {
        this.transferMapper = transferMapper;
        this.employeeMapper = employeeMapper;
        this.changeMapper = changeMapper;
        this.sysDeptService = sysDeptService;
        this.sysPostService = sysPostService;
        this.sysUserService = sysUserService;
        this.approvalReader = approvalReader;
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
        HrTransfer transfer = id == null ? null : transferMapper.selectById(id);
        if (transfer == null) {
            return null;
        }
        return new HrDocumentSnapshot<>(transfer, transfer.getId(),
                HrApplyStatus.fromCode(transfer.getStatus()));
    }

    @Override
    public HrDocumentSnapshot<HrTransfer> loadScoped(Long id, DataScope scope) {
        HrTransferVo row = id == null ? null : transferMapper.selectTransferDetail(id, scope);
        if (row == null) {
            return null;
        }
        HrTransfer transfer = transferMapper.selectById(row.getId());
        if (transfer == null) {
            return null;
        }
        return new HrDocumentSnapshot<>(transfer, transfer.getId(),
                HrApplyStatus.fromCode(transfer.getStatus()));
    }

    @Override
    public Long insertDraft(HrTransfer draft, DataScope scope) {
        HrEmployee employee = requireScopedEmployee(draft.getEmployeeId(), scope);
        requireNoInFlight(employee.getId(), null, "该员工已有在途调岗单，不能再建新的调岗单");
        // dept_id 是 NOT NULL 的快照列：草稿先取员工当前值，提交时再刷新一次。
        draft.setDeptId(employee.getDeptId());
        draft.setUserId(employee.getUserId());
        draft.setStatus(HrApplyStatus.DRAFT.code());
        transferMapper.insert(draft);
        return draft.getId();
    }

    @Override
    public int casUpdateDraft(Long id, HrTransfer draft) {
        return transferMapper.update(null, new LambdaUpdateWrapper<HrTransfer>()
                .eq(HrTransfer::getId, id)
                .in(HrTransfer::getStatus, HrApplyStatus.submittableCodes())
                .set(HrTransfer::getNewDeptId, draft.getNewDeptId())
                .set(HrTransfer::getNewPostId, draft.getNewPostId())
                .set(HrTransfer::getEffectiveDate, draft.getEffectiveDate())
                .set(HrTransfer::getReason, draft.getReason())
                .set(HrTransfer::getUpdateTime, new Date()));
    }

    @Override
    public int casDeleteDraft(Long id) {
        return transferMapper.delete(new LambdaQueryWrapper<HrTransfer>()
                .eq(HrTransfer::getId, id)
                .in(HrTransfer::getStatus, HrApplyStatus.submittableCodes()));
    }

    /**
     * 提交前定稿：在职员工 → 新部门存在且启用 → 新岗位存在且启用 → 同员工无另一张在途调岗单 →
     * 快照员工当前部门与账号（拒绝/撤回重提时刷新快照）。
     */
    @Override
    public HrSubmitPlan<TransferSnapshot> prepareSubmit(HrDocumentSnapshot<HrTransfer> document) {
        HrTransfer transfer = document.document();
        HrEmployee employee = requireActiveEmployee(transfer.getEmployeeId());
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
        return transferMapper.update(null, new LambdaUpdateWrapper<HrTransfer>()
                .eq(HrTransfer::getId, id)
                .in(HrTransfer::getStatus, HrApplyStatus.submittableCodes())
                .set(HrTransfer::getStatus, HrApplyStatus.SUBMITTED.code())
                .set(HrTransfer::getDeptId, snapshot.deptId())
                .set(HrTransfer::getUserId, snapshot.userId())
                .set(HrTransfer::getUpdateTime, submitTime));
    }

    @Override
    public int casMarkTerminal(Long id, HrApplyStatus target, Date finishTime) {
        return transferMapper.update(null, new LambdaUpdateWrapper<HrTransfer>()
                .eq(HrTransfer::getId, id)
                .eq(HrTransfer::getStatus, HrApplyStatus.SUBMITTED.code())
                .set(HrTransfer::getStatus, target.code())
                .set(HrTransfer::getUpdateTime, finishTime));
    }

    /**
     * 通过回写（与终态同一事务）：档案部门/岗位 → auth 组织镜像（账号部门 + 单值主岗位）→
     * 调岗异动行（变更前后快照、来源单据、操作人、原因）。
     */
    @Override
    public void settleApproved(Long id) {
        HrTransfer transfer = transferMapper.selectById(id);
        if (transfer == null) {
            throw new BusinessException(201, "调岗单不存在");
        }
        HrEmployee employee = employeeMapper.selectById(transfer.getEmployeeId());
        if (employee == null) {
            throw new BusinessException(201, "员工档案不存在");
        }
        Long oldDeptId = employee.getDeptId();
        Long oldPostId = employee.getPostId();

        employeeMapper.update(null, new LambdaUpdateWrapper<HrEmployee>()
                .eq(HrEmployee::getId, employee.getId())
                .set(HrEmployee::getDeptId, transfer.getNewDeptId())
                .set(HrEmployee::getPostId, transfer.getNewPostId())
                .set(HrEmployee::getUpdateTime, new Date()));
        if (employee.getUserId() != null) {
            sysUserService.syncUserOrganizationFromArchive(
                    employee.getUserId(), transfer.getNewDeptId(), transfer.getNewPostId());
        }

        HrEmployeeChange change = new HrEmployeeChange();
        change.setEmployeeId(employee.getId());
        change.setUserId(employee.getUserId());
        change.setChangeType(HrEmployeeChange.TYPE_TRANSFER);
        change.setOldDeptId(oldDeptId);
        change.setDeptId(transfer.getNewDeptId());
        change.setOldPostId(oldPostId);
        change.setPostId(transfer.getNewPostId());
        change.setEffectiveDate(transfer.getEffectiveDate());
        change.setBusinessType(HrBusinessTypes.TRANSFER);
        change.setBusinessId(transfer.getId());
        change.setOperatorUserId(operatorOf(transfer.getId()));
        change.setReason(transfer.getReason());
        changeMapper.insert(change);
    }

    @Override
    public HrTransferVo detail(Long id, DataScope scope) {
        HrTransferVo vo = id == null ? null : transferMapper.selectTransferDetail(id, scope);
        if (vo == null) {
            throw new BusinessException(201, "调岗单不存在");
        }
        return vo;
    }

    @Override
    public void bindApproval(HrTransferVo projection, BusinessApprovalSummary summary) {
        projection.setApproval(summary);
    }

    /** 发起人（人事操作员）从审批行回查；没有审批行（草稿）时为 0（异动行只在通过时写）。 */
    private Long operatorOf(Long businessId) {
        Long operator = approvalReader.latestSubmissionUserId(HrBusinessTypes.TRANSFER, businessId);
        return operator == null ? 0L : operator;
    }

    private HrEmployee requireScopedEmployee(Long employeeId, DataScope scope) {
        LocalDate today = LocalDate.now();
        HrEmployee employee = employeeId == null ? null : employeeMapper.selectById(employeeId);
        if (employee == null || employeeMapper.selectEmployeeDetail(employeeId, scope, today,
                today.plusDays(CONTRACT_EXPIRING_DAYS)) == null) {
            throw new BusinessException(201, "员工档案不存在");
        }
        return employee;
    }

    private HrEmployee requireActiveEmployee(Long employeeId) {
        HrEmployee employee = employeeId == null ? null : employeeMapper.selectById(employeeId);
        if (employee == null) {
            throw new BusinessException(201, "员工档案不存在");
        }
        if (employee.getStatus() == null || employee.getStatus() != HrEmployee.STATUS_ACTIVE) {
            throw new BusinessException(201, "仅在在职员工上发起调岗单");
        }
        return employee;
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
        Long inFlight = transferMapper.selectCount(new LambdaQueryWrapper<HrTransfer>()
                .eq(HrTransfer::getEmployeeId, employeeId)
                .eq(HrTransfer::getStatus, HrApplyStatus.SUBMITTED.code())
                .ne(selfId != null, HrTransfer::getId, selfId));
        if (inFlight != null && inFlight > 0) {
            throw new BusinessException(201, message);
        }
    }

    /** 提交快照：员工提交时的部门与账号（数据范围列与「本人」列取快照）。 */
    public record TransferSnapshot(Long deptId, Long userId) {
    }
}
