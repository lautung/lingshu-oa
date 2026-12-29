package com.lautung.lingshu.oa.attendance.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.attendance.repository.AttendanceHolidayRepository;
import com.lautung.lingshu.oa.attendance.service.AttendanceHolidayService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceHoliday;
import com.lautung.lingshu.oa.vo.attendance.AttendanceHolidayQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceHolidaySaveRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceHolidayUpdateRequest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;

/**
 * 全局节假日维护实现（#278，ADR 0073；#450 四层波，ADR 0086）：类型只收 1/2；日期唯一
 * 先查后插，并发漏网由 {@code uk_attendance_holiday_date} 兜底并翻译成同一文案；
 * 行删除硬删，同日期可重建。
 */
@Service
public class AttendanceHolidayServiceImpl implements AttendanceHolidayService {

    private final AttendanceHolidayRepository holidayRepository;

    public AttendanceHolidayServiceImpl(AttendanceHolidayRepository holidayRepository) {
        this.holidayRepository = holidayRepository;
    }

    @Override
    public IPage<AttendanceHoliday> page(Page<AttendanceHoliday> page,
                                         AttendanceHolidayQueryVo query) {
        return holidayRepository.pageByFilter(page, query.getName(), query.getDayType());
    }

    @Override
    public void saveHoliday(AttendanceHolidaySaveRequest request) {
        ensureDayTypeValid(request.getDayType());
        ensureDateAvailable(request.getHolidayDate(), null);
        try {
            holidayRepository.save(request.toEntity());
        } catch (DuplicateKeyException duplicate) {
            throw duplicateDate();
        }
    }

    @Override
    public void updateHoliday(AttendanceHolidayUpdateRequest request) {
        AttendanceHoliday existing = holidayRepository.getById(request.getId());
        if (existing == null) {
            throw new BusinessException(201, "节假日不存在");
        }
        if (request.getDayType() != null) {
            ensureDayTypeValid(request.getDayType());
        }
        if (request.getHolidayDate() != null) {
            ensureDateAvailable(request.getHolidayDate(), request.getId());
        }
        try {
            if (!holidayRepository.updateById(request.toEntity())) {
                throw new BusinessException(201, "节假日不存在");
            }
        } catch (DuplicateKeyException duplicate) {
            throw duplicateDate();
        }
    }

    @Override
    public void removeHoliday(Long id) {
        // 硬删：配置修正不走软删，同日期可重建（ADR 0073）。
        holidayRepository.removeById(id);
    }

    private void ensureDayTypeValid(Integer dayType) {
        if (dayType == null || (dayType != AttendanceHoliday.DAY_TYPE_HOLIDAY
                && dayType != AttendanceHoliday.DAY_TYPE_WORKDAY)) {
            throw new BusinessException(201, "节假日类型不合法");
        }
    }

    private void ensureDateAvailable(LocalDate date, Long excludeId) {
        if (holidayRepository.countByDateExcludingId(date, excludeId) > 0) {
            throw duplicateDate();
        }
    }

    private BusinessException duplicateDate() {
        return new BusinessException(201, "该日期已存在节假日");
    }
}
