package com.lautung.lingshu.oa.attendance.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.attendance.mapper.AttendanceLeaveTypeMapper;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveType;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * 假期类型持久化入口（#450，ADR 0086）：管理分页/选项列表、完整表单覆盖、加班入账目标
 * 判重与删除前引用计数收在这里；提交与入账两个目标查询保持独立语义不合并。
 */
@Repository
public class AttendanceLeaveTypeRepository
        extends CrudRepository<AttendanceLeaveTypeMapper, AttendanceLeaveType> {

    /** 假期类型分页：名称去空白后包含匹配、状态筛选，{@code sort_no, id} 升序。 */
    public IPage<AttendanceLeaveType> pageByFilter(Page<AttendanceLeaveType> page,
                                                   String name, Integer status) {
        LambdaQueryWrapper<AttendanceLeaveType> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(name)) {
            wrapper.apply("lower(name) like lower(concat('%', {0}, '%'))", name.trim());
        }
        if (status != null) {
            wrapper.eq(AttendanceLeaveType::getStatus, status);
        }
        wrapper.orderByAsc(AttendanceLeaveType::getSortNo).orderByAsc(AttendanceLeaveType::getId);
        return baseMapper.selectPage(page, wrapper);
    }

    /** 全部假期类型（含停用），{@code sort_no, id} 升序；发放/筛选下拉。 */
    public List<AttendanceLeaveType> listAllOrderedBySortNo() {
        return baseMapper.selectList(new LambdaQueryWrapper<AttendanceLeaveType>()
                .orderByAsc(AttendanceLeaveType::getSortNo)
                .orderByAsc(AttendanceLeaveType::getId));
    }

    /** 启用的假期类型，{@code sort_no, id} 升序；办事请假类型选项。 */
    public List<AttendanceLeaveType> listEnabledOrderedBySortNo() {
        return baseMapper.selectList(new LambdaQueryWrapper<AttendanceLeaveType>()
                .eq(AttendanceLeaveType::getStatus, AttendanceLeaveType.STATUS_ENABLED)
                .orderByAsc(AttendanceLeaveType::getSortNo)
                .orderByAsc(AttendanceLeaveType::getId));
    }

    /** 加班入账目标（{@code overtime_credit=1}，不滤启用状态）：审批通过入账用。 */
    public List<AttendanceLeaveType> listOvertimeCreditTargets() {
        return baseMapper.selectList(new LambdaQueryWrapper<AttendanceLeaveType>()
                .eq(AttendanceLeaveType::getOvertimeCredit, 1)
                .orderByAsc(AttendanceLeaveType::getId));
    }

    /** 启用的加班入账目标（{@code overtime_credit=1 AND status=1}）：提交前校验用。 */
    public List<AttendanceLeaveType> listEnabledOvertimeCreditTargets() {
        return baseMapper.selectList(new LambdaQueryWrapper<AttendanceLeaveType>()
                .eq(AttendanceLeaveType::getOvertimeCredit, 1)
                .eq(AttendanceLeaveType::getStatus, AttendanceLeaveType.STATUS_ENABLED)
                .orderByAsc(AttendanceLeaveType::getId));
    }

    /** 按主键行锁读（{@code FOR UPDATE}）；不存在或已删返回空。调用方保证为事务内首条 DB 查询。 */
    public Optional<AttendanceLeaveType> lockByIdForUpdate(Long id) {
        return getOneOpt(new LambdaQueryWrapper<AttendanceLeaveType>()
                .eq(AttendanceLeaveType::getId, id)
                .last("FOR UPDATE"), false);
    }

    /** 完整表单覆盖（含 remark 与唯一槽位，显式 set 不被空值策略跳过；刷新 update_time）。 */
    public int updateFullForm(AttendanceLeaveType type) {
        return baseMapper.update(null, new LambdaUpdateWrapper<AttendanceLeaveType>()
                .eq(AttendanceLeaveType::getId, type.getId())
                .set(AttendanceLeaveType::getName, type.getName())
                .set(AttendanceLeaveType::getBalanceRequired, type.getBalanceRequired())
                .set(AttendanceLeaveType::getOvertimeCredit, type.getOvertimeCredit())
                .set(AttendanceLeaveType::getOvertimeCreditSlot, type.getOvertimeCreditSlot())
                .set(AttendanceLeaveType::getStatus, type.getStatus())
                .set(AttendanceLeaveType::getSortNo, type.getSortNo())
                .set(AttendanceLeaveType::getRemark, type.getRemark())
                .set(AttendanceLeaveType::getUpdateTime, new Date()));
    }

    /** 软删前释放加班入账目标唯一槽位，避免已删行长期占用唯一索引。 */
    public void releaseOvertimeCreditSlot(Long id) {
        baseMapper.update(null, new LambdaUpdateWrapper<AttendanceLeaveType>()
                .eq(AttendanceLeaveType::getId, id)
                .set(AttendanceLeaveType::getOvertimeCreditSlot, null));
    }

    /** 加班入账目标占用数；编辑时排除自身行。 */
    public long countOvertimeCreditTargetsExcludingId(Long excludeId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<AttendanceLeaveType>()
                .eq(AttendanceLeaveType::getOvertimeCredit, 1)
                .ne(excludeId != null, AttendanceLeaveType::getId, excludeId));
        return count == null ? 0L : count;
    }

    /** 类型引用流水数（删除前校验）。 */
    public long countLedgerReferences(Long leaveTypeId) {
        return baseMapper.countLedgerReferences(leaveTypeId);
    }

    /** 类型引用请假单数（删除前校验）。 */
    public long countLeaveReferences(Long leaveTypeId) {
        return baseMapper.countLeaveReferences(leaveTypeId);
    }
}
