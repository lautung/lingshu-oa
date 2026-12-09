package com.lautung.lingshu.oa.schedule.service;

import com.lautung.lingshu.oa.vo.schedule.MeetingRoomSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomUpdateRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomVo;

import java.util.List;

/**
 * 会议室主数据（#389，ADR 0080 §3）：资源配置，不套数据范围；有历史预约只停用不删除。
 */
public interface MeetingRoomService {

    /** 全部会议室（含停用），按 sortOrder/名称排序；后台管理页用。 */
    List<MeetingRoomVo> list();

    /** 启用会议室下拉（办事预约用）。 */
    List<MeetingRoomVo> listEnabled();

    /** 新建：名称存活唯一、开放时段成对且同日有序、容纳人数为正。 */
    MeetingRoomVo save(MeetingRoomSaveRequest request);

    /** 修改：同新增校验，另要求 id 存在。 */
    MeetingRoomVo update(MeetingRoomUpdateRequest request);

    /** 启停：停用后禁止新预约，既有预约保留展示。 */
    MeetingRoomVo changeStatus(Long id, Integer status);

    /** 删除：有过历史预约的会议室 201 拒绝，只允许从未被预约过的。 */
    void remove(Long id);
}
