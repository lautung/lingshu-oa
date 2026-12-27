package com.lautung.lingshu.oa.hr.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.hr.mapper.HrResignMapper;
import com.lautung.lingshu.oa.model.hr.HrApplyStatus;
import com.lautung.lingshu.oa.model.hr.HrResign;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrResignQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrResignVo;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.List;

/**
 * 离职单持久化入口（#451，ADR 0086）：按员工读、带范围详情、草稿/提交/终态 CAS、在途防重
 * 与离职原因字典跨表读收在这里，service/adapter 不再构造 Wrapper。注解 SQL 原样转发。
 */
@Repository
public class HrResignRepository extends CrudRepository<HrResignMapper, HrResign> {

    /** 某员工的离职单列表：可选状态筛选，同档范围；query 可为 null。 */
    public List<HrResignVo> listByEmployee(Long employeeId, HrResignQueryVo query, DataScope scope) {
        return baseMapper.selectResignsByEmployee(employeeId, query, scope);
    }

    /** 带五档数据范围的离职单详情；范围外或不存在返回 null。 */
    public HrResignVo findScopedDetail(Long id, DataScope scope) {
        return baseMapper.selectResignDetail(id, scope);
    }

    /** 行锁读存活离职单；不存在或已删返回 null。 */
    public HrResign findByIdForUpdate(Long id) {
        return id == null ? null : baseMapper.selectByIdForUpdate(id);
    }

    /** 草稿 CAS 更新：可编辑状态（草稿/拒绝/撤回）才更新；返回影响行数。 */
    public int casUpdateDraft(Long id, HrResign draft) {
        return baseMapper.update(null, new LambdaUpdateWrapper<HrResign>()
                .eq(HrResign::getId, id)
                .in(HrResign::getStatus, HrApplyStatus.submittableCodes())
                .set(HrResign::getLeaveDate, draft.getLeaveDate())
                .set(HrResign::getReasonCode, draft.getReasonCode())
                .set(HrResign::getHandoverNote, draft.getHandoverNote())
                .set(HrResign::getUpdateTime, new Date()));
    }

    /** 草稿 CAS 删除（仅草稿可删，逻辑删）；返回影响行数。 */
    public int casDeleteDraft(Long id) {
        return baseMapper.delete(new LambdaQueryWrapper<HrResign>()
                .eq(HrResign::getId, id)
                .eq(HrResign::getStatus, HrApplyStatus.DRAFT.code()));
    }

    /** 提交 CAS：写入状态、部门/账号快照与提交时间；返回影响行数。 */
    public int casMarkSubmitted(Long id, Long deptId, Long userId, Date submitTime) {
        return baseMapper.update(null, new LambdaUpdateWrapper<HrResign>()
                .eq(HrResign::getId, id)
                .in(HrResign::getStatus, HrApplyStatus.submittableCodes())
                .set(HrResign::getStatus, HrApplyStatus.SUBMITTED.code())
                .set(HrResign::getDeptId, deptId)
                .set(HrResign::getUserId, userId)
                .set(HrResign::getUpdateTime, submitTime));
    }

    /** 终态 CAS：审批中 → 目标终态并写完成时间；返回影响行数。 */
    public int casMarkTerminal(Long id, HrApplyStatus target, Date finishTime) {
        return baseMapper.update(null, new LambdaUpdateWrapper<HrResign>()
                .eq(HrResign::getId, id)
                .eq(HrResign::getStatus, HrApplyStatus.SUBMITTED.code())
                .set(HrResign::getStatus, target.code())
                .set(HrResign::getUpdateTime, finishTime));
    }

    /** 同员工是否已有另一张在途离职单（新建与重提防重，排除自身）。 */
    public boolean existsInFlightExcluding(Long employeeId, Long excludeId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<HrResign>()
                .eq(HrResign::getEmployeeId, employeeId)
                .eq(HrResign::getStatus, HrApplyStatus.SUBMITTED.code())
                .ne(excludeId != null, HrResign::getId, excludeId));
        return count != null && count > 0;
    }

    /** 该员工是否存在未删除离职单（删除保护用）。 */
    public boolean existsByEmployeeId(Long employeeId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<HrResign>()
                .eq(HrResign::getEmployeeId, employeeId));
        return count != null && count > 0;
    }

    /** 启用中的离职原因字典项数（0 = 不存在或已停用）。 */
    public int countEnabledReason(String reasonCode) {
        return baseMapper.countEnabledReason(reasonCode);
    }

    /** 启用中的离职原因标签（调用前先确认 {@link #countEnabledReason} 大于 0）。 */
    public String enabledReasonLabel(String reasonCode) {
        return baseMapper.selectEnabledReasonLabel(reasonCode);
    }

    /** 离职原因标签（不看启停）；历史回写用，读不到时调用方回退原值。 */
    public String reasonLabel(String reasonCode) {
        return baseMapper.selectReasonLabel(reasonCode);
    }
}
