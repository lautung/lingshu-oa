package com.lautung.lingshu.oa.hr.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.mapper.HrEmployeeChangeMapper;
import com.lautung.lingshu.oa.hr.mapper.HrEmployeeMapper;
import com.lautung.lingshu.oa.hr.mapper.HrResignMapper;
import com.lautung.lingshu.oa.hr.service.HrEmployeeScopeGuard;
import com.lautung.lingshu.oa.model.hr.HrApplyStatus;
import com.lautung.lingshu.oa.model.hr.HrBusinessTypes;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.model.hr.HrEmployeeChange;
import com.lautung.lingshu.oa.model.hr.HrResign;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.vo.hr.HrResignVo;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import org.springframework.stereotype.Component;

import java.util.Date;

/**
 * 离职单适配器（#379，ADR 0071 §离职单）：生命周期 module 的离职领域差异唯一落点。
 *
 * <p>提交前校验（在职员工、原因字典项存在且启用、同员工无在途离职单）、提交快照
 * （员工部门与账号快照）、摘要文案、终态回写（档案置离职 + leave_date、离职异动、
 * auth 停用账号 + token_version 推进）与 VO 投影都在这里。离职日期在未来也立即停用：
 * 不引按日期的定时任务（ADR 0071）。
 */
@Component
public class HrResignDocumentAdapter
        implements HrDocumentAdapter<HrResign, HrResignDocumentAdapter.ResignSnapshot,
        HrResignVo> {

    private final HrResignMapper resignMapper;

    private final HrEmployeeMapper employeeMapper;

    private final HrEmployeeChangeMapper changeMapper;

    private final SysUserService sysUserService;

    private final BusinessApprovalReader approvalReader;

    private final HrEmployeeScopeGuard scopeGuard;

    public HrResignDocumentAdapter(HrResignMapper resignMapper,
                                   HrEmployeeMapper employeeMapper,
                                   HrEmployeeChangeMapper changeMapper,
                                   SysUserService sysUserService,
                                   BusinessApprovalReader approvalReader,
                                   HrEmployeeScopeGuard scopeGuard) {
        this.resignMapper = resignMapper;
        this.employeeMapper = employeeMapper;
        this.changeMapper = changeMapper;
        this.sysUserService = sysUserService;
        this.approvalReader = approvalReader;
        this.scopeGuard = scopeGuard;
    }

    @Override
    public String businessType() {
        return HrBusinessTypes.RESIGN;
    }

    @Override
    public String label() {
        return "离职单";
    }

    @Override
    public HrDocumentSnapshot<HrResign> load(Long id) {
        HrResign resign = id == null ? null : resignMapper.selectById(id);
        if (resign == null) {
            return null;
        }
        return new HrDocumentSnapshot<>(resign, resign.getId(),
                HrApplyStatus.fromCode(resign.getStatus()));
    }

    @Override
    public HrDocumentSnapshot<HrResign> loadScoped(Long id, DataScope scope) {
        HrResignVo row = id == null ? null : resignMapper.selectResignDetail(id, scope);
        if (row == null) {
            return null;
        }
        HrResign resign = resignMapper.selectById(row.getId());
        if (resign == null) {
            return null;
        }
        return new HrDocumentSnapshot<>(resign, resign.getId(),
                HrApplyStatus.fromCode(resign.getStatus()));
    }

    @Override
    public Long insertDraft(HrResign draft, DataScope scope) {
        HrEmployee employee = scopeGuard.require(draft.getEmployeeId(), scope);
        requireNoInFlight(employee.getId(), null, "该员工已有在途离职单，不能再建新的离职单");
        // dept_id 是 NOT NULL 的快照列：草稿先取员工当前值，提交时再刷新一次。
        draft.setDeptId(employee.getDeptId());
        draft.setUserId(employee.getUserId());
        draft.setStatus(HrApplyStatus.DRAFT.code());
        resignMapper.insert(draft);
        return draft.getId();
    }

    @Override
    public int casUpdateDraft(Long id, HrResign draft) {
        return resignMapper.update(null, new LambdaUpdateWrapper<HrResign>()
                .eq(HrResign::getId, id)
                .in(HrResign::getStatus, HrApplyStatus.submittableCodes())
                .set(HrResign::getLeaveDate, draft.getLeaveDate())
                .set(HrResign::getReasonCode, draft.getReasonCode())
                .set(HrResign::getHandoverNote, draft.getHandoverNote())
                .set(HrResign::getUpdateTime, new Date()));
    }

    @Override
    public int casDeleteDraft(Long id) {
        return resignMapper.delete(new LambdaQueryWrapper<HrResign>()
                .eq(HrResign::getId, id)
                .in(HrResign::getStatus, HrApplyStatus.submittableCodes()));
    }

    /**
     * 提交前定稿：在职员工 → 原因字典项存在且启用 → 同员工无另一张在途离职单 →
     * 快照员工当前部门与账号（拒绝/撤回重提时刷新快照）。
     */
    @Override
    public HrSubmitPlan<ResignSnapshot> prepareSubmit(HrDocumentSnapshot<HrResign> document) {
        HrResign resign = document.document();
        HrEmployee employee = requireActiveEmployee(resign.getEmployeeId());
        String reasonLabel = requireEnabledReason(resign.getReasonCode());
        requireNoInFlight(employee.getId(), document.id(), "该员工已有在途离职单，不能重复提交");

        ResignSnapshot snapshot = new ResignSnapshot(employee.getDeptId(), employee.getUserId());
        String summary = employee.getName() + "（" + employee.getEmployeeNo() + "）"
                + resign.getLeaveDate() + " 离职，原因：" + reasonLabel;
        return new HrSubmitPlan<>(snapshot, summary);
    }

    @Override
    public int casMarkSubmitted(Long id, ResignSnapshot snapshot, Date submitTime) {
        return resignMapper.update(null, new LambdaUpdateWrapper<HrResign>()
                .eq(HrResign::getId, id)
                .in(HrResign::getStatus, HrApplyStatus.submittableCodes())
                .set(HrResign::getStatus, HrApplyStatus.SUBMITTED.code())
                .set(HrResign::getDeptId, snapshot.deptId())
                .set(HrResign::getUserId, snapshot.userId())
                .set(HrResign::getUpdateTime, submitTime));
    }

    @Override
    public int casMarkTerminal(Long id, HrApplyStatus target, Date finishTime) {
        return resignMapper.update(null, new LambdaUpdateWrapper<HrResign>()
                .eq(HrResign::getId, id)
                .eq(HrResign::getStatus, HrApplyStatus.SUBMITTED.code())
                .set(HrResign::getStatus, target.code())
                .set(HrResign::getUpdateTime, finishTime));
    }

    /**
     * 通过回写（与终态同一事务）：档案置离职并记 {@code leave_date} → 离职异动行 →
     * auth 停用账号（{@code status=0} + 推进 {@code token_version} + {@code disableUser}）。
     * 离职日期在未来也立即停用（ADR 0071）；保留在线会话行，下次核验失败。
     */
    @Override
    public void settleApproved(Long id) {
        HrResign resign = resignMapper.selectById(id);
        if (resign == null) {
            throw new BusinessException(201, "离职单不存在");
        }
        HrEmployee employee = employeeMapper.selectById(resign.getEmployeeId());
        if (employee == null) {
            throw new BusinessException(201, "员工档案不存在");
        }

        employeeMapper.update(null, new LambdaUpdateWrapper<HrEmployee>()
                .eq(HrEmployee::getId, employee.getId())
                .set(HrEmployee::getStatus, HrEmployee.STATUS_RESIGNED)
                .set(HrEmployee::getLeaveDate, resign.getLeaveDate())
                .set(HrEmployee::getUpdateTime, new Date()));

        HrEmployeeChange change = new HrEmployeeChange();
        change.setEmployeeId(employee.getId());
        // 本人列取提交时的账号快照（casMarkSubmitted 落的 resign.user_id），不是审批时的当前绑定：
        // 提交后改绑账号不该让异动行的数据范围归属漂移。
        change.setUserId(resign.getUserId());
        change.setChangeType(HrEmployeeChange.TYPE_RESIGN);
        change.setOldDeptId(employee.getDeptId());
        change.setDeptId(employee.getDeptId());
        change.setOldPostId(employee.getPostId());
        change.setPostId(employee.getPostId());
        change.setEffectiveDate(resign.getLeaveDate());
        change.setBusinessType(HrBusinessTypes.RESIGN);
        change.setBusinessId(resign.getId());
        change.setOperatorUserId(operatorOf(resign.getId()));
        // 台账写字典标签而非代码（ADR 0071 §异动「原因」）：历史行不因字典改停用而退回成 1/2/3/9。
        change.setReason(resignReasonText(resign.getReasonCode()));
        changeMapper.insert(change);

        if (employee.getUserId() != null) {
            sysUserService.deactivateUserOnResign(employee.getUserId());
        }
    }

    @Override
    public HrResignVo detail(Long id, DataScope scope) {
        HrResignVo vo = id == null ? null : resignMapper.selectResignDetail(id, scope);
        if (vo == null) {
            throw new BusinessException(201, "离职单不存在");
        }
        return vo;
    }

    @Override
    public void bindApproval(HrResignVo projection, BusinessApprovalSummary summary) {
        projection.setApproval(summary);
    }

    private Long operatorOf(Long businessId) {
        Long operator = approvalReader.latestSubmissionUserId(HrBusinessTypes.RESIGN, businessId);
        return operator == null ? 0L : operator;
    }

    private HrEmployee requireActiveEmployee(Long employeeId) {
        HrEmployee employee = employeeId == null ? null : employeeMapper.selectById(employeeId);
        if (employee == null) {
            throw new BusinessException(201, "员工档案不存在");
        }
        if (employee.getStatus() == null || employee.getStatus() != HrEmployee.STATUS_ACTIVE) {
            throw new BusinessException(201, "仅在在职员工上发起离职单");
        }
        return employee;
    }

    /** 原因字典项必须存在且启用；返回标签用于摘要（读不到标签回退原值）。 */
    private String requireEnabledReason(String reasonCode) {
        String code = HrApplyTexts.trimToNull(reasonCode);
        if (code == null) {
            throw new BusinessException(201, "离职原因不能为空");
        }
        if (resignMapper.countEnabledReason(code) <= 0) {
            throw new BusinessException(201, "离职原因不存在或已停用");
        }
        String label = HrApplyTexts.trimToNull(resignMapper.selectEnabledReasonLabel(code));
        return label == null ? code : label;
    }

    /**
     * 台账里的离职原因文案：字典标签优先，读不到就回退原值（不因字典被删而丢信息）。
     */
    private String resignReasonText(String reasonCode) {
        String code = HrApplyTexts.trimToNull(reasonCode);
        if (code == null) {
            return null;
        }
        String label = HrApplyTexts.trimToNull(resignMapper.selectReasonLabel(code));
        return label == null ? code : label;
    }

    private void requireNoInFlight(Long employeeId, Long selfId, String message) {
        Long inFlight = resignMapper.selectCount(new LambdaQueryWrapper<HrResign>()
                .eq(HrResign::getEmployeeId, employeeId)
                .eq(HrResign::getStatus, HrApplyStatus.SUBMITTED.code())
                .ne(selfId != null, HrResign::getId, selfId));
        if (inFlight != null && inFlight > 0) {
            throw new BusinessException(201, message);
        }
    }

    /** 提交快照：员工提交时的部门与账号（数据范围列与「本人」列取快照）。 */
    public record ResignSnapshot(Long deptId, Long userId) {
    }
}
