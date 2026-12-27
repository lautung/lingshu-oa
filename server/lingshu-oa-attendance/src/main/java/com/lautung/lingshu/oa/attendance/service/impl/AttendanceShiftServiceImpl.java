package com.lautung.lingshu.oa.attendance.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.attendance.repository.AttendanceGroupRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceShiftRepository;
import com.lautung.lingshu.oa.attendance.service.AttendanceShiftService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceShift;
import com.lautung.lingshu.oa.vo.attendance.AttendanceShiftQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceShiftSaveRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceShiftUpdateRequest;
import org.springframework.stereotype.Service;

import java.time.LocalTime;
import java.util.List;

/**
 * 班次 CRUD 实现（#278，ADR 0073；#450 四层波，ADR 0086）：下班晚于上班（同一天内）、
 * 午休成对且有序、宽限分钟非负；被考勤组绑定的班次不能删除。
 *
 * <p>更新按完整表单覆盖（名称/时刻必填，午休成对为空=清除），不走「空=不覆盖」的
 * 缺省策略——午休是成对展示值，部分更新要么清不掉、要么静默清掉，都不诚实。
 */
@Service
public class AttendanceShiftServiceImpl implements AttendanceShiftService {

    private final AttendanceShiftRepository shiftRepository;

    private final AttendanceGroupRepository groupRepository;

    public AttendanceShiftServiceImpl(AttendanceShiftRepository shiftRepository,
                                      AttendanceGroupRepository groupRepository) {
        this.shiftRepository = shiftRepository;
        this.groupRepository = groupRepository;
    }

    @Override
    public IPage<AttendanceShift> page(Page<AttendanceShift> page, AttendanceShiftQueryVo query) {
        return shiftRepository.pageByFilter(page, query.getName());
    }

    @Override
    public List<AttendanceShift> options() {
        return shiftRepository.listAllOrderedById();
    }

    @Override
    public void saveShift(AttendanceShiftSaveRequest request) {
        validateTimes(request.getStartTime(), request.getEndTime(),
                request.getLunchStart(), request.getLunchEnd());
        shiftRepository.save(request.toEntity());
    }

    @Override
    public void updateShift(AttendanceShiftUpdateRequest request) {
        AttendanceShift existing = shiftRepository.getById(request.getId());
        if (existing == null) {
            throw new BusinessException(201, "班次不存在");
        }
        validateTimes(request.getStartTime(), request.getEndTime(),
                request.getLunchStart(), request.getLunchEnd());
        // 完整表单覆盖：午休用显式 set 写 NULL（updateById 的空值策略会跳过 null，清不掉午休）。
        if (shiftRepository.updateFullForm(request.toEntity()) <= 0) {
            throw new BusinessException(201, "班次不存在");
        }
    }

    @Override
    public void removeShift(Long id) {
        if (groupRepository.countByShiftId(id) > 0) {
            throw new BusinessException(201, "仍有考勤组绑定该班次，不能删除");
        }
        shiftRepository.removeById(id);
    }

    private void validateTimes(LocalTime start, LocalTime end,
                               LocalTime lunchStart, LocalTime lunchEnd) {
        if (!end.isAfter(start)) {
            throw new BusinessException(201, "下班时刻必须晚于上班时刻");
        }
        if ((lunchStart == null) != (lunchEnd == null)) {
            throw new BusinessException(201, "午休开始与结束必须同时填写");
        }
        if (lunchStart != null && !lunchEnd.isAfter(lunchStart)) {
            throw new BusinessException(201, "午休结束必须晚于午休开始");
        }
    }
}
