package com.lautung.lingshu.oa.attendance.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveType;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeSaveRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveTypeUpdateRequest;

import java.util.List;

/**
 * 假期类型 CRUD（#280，ADR 0073；#450 四层波，ADR 0086）：类型被流水与请假单引用后只能
 * 停用不删除；加班入账目标全局唯一（更新时排除自身）。
 */
public interface AttendanceLeaveTypeService {

    /** 假期类型分页：名称包含匹配、状态筛选，sort_no/id 升序。 */
    IPage<AttendanceLeaveType> page(Page<AttendanceLeaveType> page,
                                    AttendanceLeaveTypeQueryVo query);

    /** 全部假期类型选项（含停用），sort_no/id 升序。 */
    List<AttendanceLeaveType> options();

    void saveType(AttendanceLeaveTypeSaveRequest request);

    void updateType(AttendanceLeaveTypeUpdateRequest request);

    void removeType(Long id);
}
