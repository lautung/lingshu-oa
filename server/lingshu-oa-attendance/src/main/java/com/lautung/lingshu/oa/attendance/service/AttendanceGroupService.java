package com.lautung.lingshu.oa.attendance.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.vo.attendance.AttendanceGroupQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceGroupSaveRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceGroupUpdateRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceGroupVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceMemberVo;

import java.util.List;

/**
 * 考勤组 CRUD（#278，ADR 0073；#450 四层波，ADR 0086）：绑一个班次、每周工作日多选、成员直接选人。
 * 成员关系一人最多一组（唯一索引兜底）；成员移除是硬删；组删除连带清成员行。
 */
public interface AttendanceGroupService {

    /** 考勤组分页：join 班次名称与成员数，可选名称包含匹配。 */
    IPage<AttendanceGroupVo> page(Page<AttendanceGroupVo> page, AttendanceGroupQueryVo query);

    /** 成员候选：启用且未删用户，按用户名、id 升序。 */
    List<SysUser> userOptions();

    void saveGroup(AttendanceGroupSaveRequest request);

    void updateGroup(AttendanceGroupUpdateRequest request);

    void removeGroup(Long id);

    List<AttendanceMemberVo> findMembers(Long groupId);
}
