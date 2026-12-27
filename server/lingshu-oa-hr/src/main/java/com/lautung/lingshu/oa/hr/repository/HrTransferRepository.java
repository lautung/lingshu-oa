package com.lautung.lingshu.oa.hr.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.hr.mapper.HrTransferMapper;
import com.lautung.lingshu.oa.model.hr.HrApplyStatus;
import com.lautung.lingshu.oa.model.hr.HrTransfer;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrTransferQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrTransferVo;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.List;

/**
 * 调岗单持久化入口（#451，ADR 0086）：按员工读、带范围详情、草稿/提交/终态 CAS 与在途防重
 * 收在这里，service/adapter 不再构造 Wrapper。数据范围落在单据上的员工部门/账号快照（XML 不变）。
 */
@Repository
public class HrTransferRepository extends CrudRepository<HrTransferMapper, HrTransfer> {

    /** 某员工的调岗单列表：可选状态筛选，同档范围；query 可为 null。 */
    public List<HrTransferVo> listByEmployee(Long employeeId, HrTransferQueryVo query, DataScope scope) {
        return baseMapper.selectTransfersByEmployee(employeeId, query, scope);
    }

    /** 带五档数据范围的调岗单详情；范围外或不存在返回 null。 */
    public HrTransferVo findScopedDetail(Long id, DataScope scope) {
        return baseMapper.selectTransferDetail(id, scope);
    }

    /** 行锁读存活调岗单；不存在或已删返回 null。 */
    public HrTransfer findByIdForUpdate(Long id) {
        return id == null ? null : baseMapper.selectByIdForUpdate(id);
    }

    /** 草稿 CAS 更新：可编辑状态（草稿/拒绝/撤回）才更新；返回影响行数。 */
    public int casUpdateDraft(Long id, HrTransfer draft) {
        return baseMapper.update(null, new LambdaUpdateWrapper<HrTransfer>()
                .eq(HrTransfer::getId, id)
                .in(HrTransfer::getStatus, HrApplyStatus.submittableCodes())
                .set(HrTransfer::getNewDeptId, draft.getNewDeptId())
                .set(HrTransfer::getNewPostId, draft.getNewPostId())
                .set(HrTransfer::getEffectiveDate, draft.getEffectiveDate())
                .set(HrTransfer::getReason, draft.getReason())
                .set(HrTransfer::getUpdateTime, new Date()));
    }

    /** 草稿 CAS 删除（仅草稿可删，逻辑删）；返回影响行数。 */
    public int casDeleteDraft(Long id) {
        return baseMapper.delete(new LambdaQueryWrapper<HrTransfer>()
                .eq(HrTransfer::getId, id)
                .eq(HrTransfer::getStatus, HrApplyStatus.DRAFT.code()));
    }

    /** 提交 CAS：写入状态、部门/账号快照与提交时间；返回影响行数。 */
    public int casMarkSubmitted(Long id, Long deptId, Long userId, Date submitTime) {
        return baseMapper.update(null, new LambdaUpdateWrapper<HrTransfer>()
                .eq(HrTransfer::getId, id)
                .in(HrTransfer::getStatus, HrApplyStatus.submittableCodes())
                .set(HrTransfer::getStatus, HrApplyStatus.SUBMITTED.code())
                .set(HrTransfer::getDeptId, deptId)
                .set(HrTransfer::getUserId, userId)
                .set(HrTransfer::getUpdateTime, submitTime));
    }

    /** 终态 CAS：审批中 → 目标终态并写完成时间；返回影响行数。 */
    public int casMarkTerminal(Long id, HrApplyStatus target, Date finishTime) {
        return baseMapper.update(null, new LambdaUpdateWrapper<HrTransfer>()
                .eq(HrTransfer::getId, id)
                .eq(HrTransfer::getStatus, HrApplyStatus.SUBMITTED.code())
                .set(HrTransfer::getStatus, target.code())
                .set(HrTransfer::getUpdateTime, finishTime));
    }

    /** 同员工是否已有另一张在途调岗单（新建与重提防重，排除自身）。 */
    public boolean existsInFlightExcluding(Long employeeId, Long excludeId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<HrTransfer>()
                .eq(HrTransfer::getEmployeeId, employeeId)
                .eq(HrTransfer::getStatus, HrApplyStatus.SUBMITTED.code())
                .ne(excludeId != null, HrTransfer::getId, excludeId));
        return count != null && count > 0;
    }

    /** 该员工是否存在未删除调岗单（删除保护用）。 */
    public boolean existsByEmployeeId(Long employeeId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<HrTransfer>()
                .eq(HrTransfer::getEmployeeId, employeeId));
        return count != null && count > 0;
    }
}
