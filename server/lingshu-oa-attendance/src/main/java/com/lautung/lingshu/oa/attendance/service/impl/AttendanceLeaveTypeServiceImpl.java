package com.lautung.lingshu.oa.attendance.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveTypeRepository;
import com.lautung.lingshu.oa.attendance.service.AttendanceLeaveTypeService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveType;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeSaveRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeUpdateRequest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 假期类型 CRUD 实现（#280，ADR 0073；#450 四层波，ADR 0086）。
 *
 * <p>类型被流水或请假单引用后不能删除（201 提示停用），未引用时可作配置修正逻辑删除。
 * 加班入账目标全局唯一：更新时 {@code ne(id, self)} 排除自身，自更新幂等；写路径
 * 统一走事务内行锁 + 数据库唯一槽位 {@code uk_attendance_leave_type_overtime_credit_slot}
 * 兜底并翻译 {@link DuplicateKeyException}（#493）。
 * 更新按完整表单覆盖（含 status），停用即 status=0，历史流水照读。
 */
@Service
public class AttendanceLeaveTypeServiceImpl implements AttendanceLeaveTypeService {

    private final AttendanceLeaveTypeRepository leaveTypeRepository;

    public AttendanceLeaveTypeServiceImpl(AttendanceLeaveTypeRepository leaveTypeRepository) {
        this.leaveTypeRepository = leaveTypeRepository;
    }

    @Override
    public IPage<AttendanceLeaveType> page(Page<AttendanceLeaveType> page,
                                           AttendanceLeaveTypeQueryVo query) {
        return leaveTypeRepository.pageByFilter(page, query.getName(), query.getStatus());
    }

    @Override
    public List<AttendanceLeaveType> options() {
        return leaveTypeRepository.listAllOrderedBySortNo();
    }

    @Override
    @Transactional
    public void saveType(AttendanceLeaveTypeSaveRequest request) {
        ensureOvertimeCreditFree(request.getOvertimeCredit(), null);
        try {
            leaveTypeRepository.save(request.toEntity());
        } catch (DuplicateKeyException duplicate) {
            throw overtimeCreditExists();
        }
    }

    @Override
    @Transactional
    public void updateType(AttendanceLeaveTypeUpdateRequest request) {
        if (leaveTypeRepository.lockByIdForUpdate(request.getId()).isEmpty()) {
            throw leaveTypeNotFound();
        }
        ensureOvertimeCreditFree(request.getOvertimeCredit(), request.getId());
        AttendanceLeaveType type = request.toEntity();
        // 完整表单覆盖：remark 允许清空，显式 set 写空串（updateById 的空值策略会跳过 null）。
        try {
            if (leaveTypeRepository.updateFullForm(type) <= 0) {
                throw leaveTypeNotFound();
            }
        } catch (DuplicateKeyException duplicate) {
            throw overtimeCreditExists();
        }
    }

    @Override
    @Transactional
    public void removeType(Long id) {
        if (leaveTypeRepository.lockByIdForUpdate(id).isEmpty()) {
            throw leaveTypeNotFound();
        }
        if (leaveTypeRepository.countLedgerReferences(id) > 0
                || leaveTypeRepository.countLeaveReferences(id) > 0) {
            throw new BusinessException(201, "假期类型已被引用，只能停用");
        }
        leaveTypeRepository.releaseOvertimeCreditSlot(id);
        leaveTypeRepository.removeById(id);
    }

    private void ensureOvertimeCreditFree(Integer overtimeCredit, Long selfId) {
        if (overtimeCredit == null || overtimeCredit != 1) {
            return;
        }
        if (leaveTypeRepository.countOvertimeCreditTargetsExcludingId(selfId) > 0) {
            throw overtimeCreditExists();
        }
    }

    private static BusinessException leaveTypeNotFound() {
        return new BusinessException(201, "假期类型不存在");
    }

    private static BusinessException overtimeCreditExists() {
        return new BusinessException(201, "加班入账目标已存在");
    }
}
