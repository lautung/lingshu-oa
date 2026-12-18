package com.lautung.lingshu.oa.attendance.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.attendance.AttendanceHoliday;
import com.lautung.lingshu.oa.vo.attendance.AttendanceHolidayQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceHolidaySaveRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceHolidayUpdateRequest;

/**
 * 全局节假日维护（#278，ADR 0073；#450 四层波，ADR 0086）：日期唯一、类型 1 休假日 / 2 补班日；
 * 行删除为硬删（配置修正，操作日志留痕）。
 */
public interface AttendanceHolidayService {

    /** 节假日分页：名称包含匹配、类型筛选，日期倒序。 */
    IPage<AttendanceHoliday> page(Page<AttendanceHoliday> page, AttendanceHolidayQueryVo query);

    void saveHoliday(AttendanceHolidaySaveRequest request);

    void updateHoliday(AttendanceHolidayUpdateRequest request);

    void removeHoliday(Long id);
}
