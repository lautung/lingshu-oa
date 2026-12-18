package com.lautung.lingshu.oa.attendance.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.attendance.AttendanceShift;
import com.lautung.lingshu.oa.vo.attendance.AttendanceShiftQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceShiftSaveRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceShiftUpdateRequest;

import java.util.List;

/**
 * 班次 CRUD（#278，ADR 0073；#450 四层波，ADR 0086）：可建多个班次定义；时刻必须同一天内
 * （下班晚于上班），不支持跨天班。午休只用于展示与日工时折算。
 */
public interface AttendanceShiftService {

    /** 班次分页：名称包含匹配，id 升序。 */
    IPage<AttendanceShift> page(Page<AttendanceShift> page, AttendanceShiftQueryVo query);

    /** 全部班次选项，id 升序。 */
    List<AttendanceShift> options();

    void saveShift(AttendanceShiftSaveRequest request);

    void updateShift(AttendanceShiftUpdateRequest request);

    void removeShift(Long id);
}
