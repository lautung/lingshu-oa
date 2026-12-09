package com.lautung.lingshu.oa.schedule.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import com.lautung.lingshu.oa.schedule.mapper.MeetingRoomMapper;
import com.lautung.lingshu.oa.schedule.service.MeetingRoomService;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomUpdateRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 会议室主数据实现（#389，ADR 0080 §3）。
 *
 * <p>两条「命名 201」规则只在服务层，不落库：名称在存活记录内唯一、开放时段成对且同日有序。
 * 停用后不自动取消既有预约；有过历史预约的会议室删除直接 201 拒绝（只停用）。
 */
@Service
public class MeetingRoomServiceImpl implements MeetingRoomService {

    private static final int STATUS_ENABLED = 1;
    private static final int STATUS_DISABLED = 0;

    private final MeetingRoomMapper roomMapper;

    public MeetingRoomServiceImpl(MeetingRoomMapper roomMapper) {
        this.roomMapper = roomMapper;
    }

    @Override
    public List<MeetingRoomVo> list() {
        return toVos(roomMapper.selectList(new LambdaQueryWrapper<MeetingRoom>()
                .orderByAsc(MeetingRoom::getSortOrder)
                .orderByAsc(MeetingRoom::getId)));
    }

    @Override
    public List<MeetingRoomVo> listEnabled() {
        return toVos(roomMapper.selectList(new LambdaQueryWrapper<MeetingRoom>()
                .eq(MeetingRoom::getStatus, STATUS_ENABLED)
                .orderByAsc(MeetingRoom::getSortOrder)
                .orderByAsc(MeetingRoom::getId)));
    }

    @Override
    @Transactional
    public MeetingRoomVo save(MeetingRoomSaveRequest request) {
        validate(request);
        requireNameAvailable(request.getName(), null);
        MeetingRoom room = new MeetingRoom();
        apply(room, request);
        room.setStatus(STATUS_ENABLED);
        roomMapper.insert(room);
        return toVo(room, false);
    }

    @Override
    @Transactional
    public MeetingRoomVo update(MeetingRoomUpdateRequest request) {
        MeetingRoom room = requireRoom(request.getId());
        validate(request);
        requireNameAvailable(request.getName(), request.getId());
        apply(room, request);
        // 显式 set（#398）：updateById 的 NOT_NULL 策略会跳过 null，前端把开放时段/位置/备注
        // 清空后仍保留旧值——「全天开放」就永远改不回来。0 行即并发删了这条会议室。
        int changed = roomMapper.update(null, new LambdaUpdateWrapper<MeetingRoom>()
                .eq(MeetingRoom::getId, room.getId())
                .set(MeetingRoom::getName, room.getName())
                .set(MeetingRoom::getLocation, room.getLocation())
                .set(MeetingRoom::getCapacity, room.getCapacity())
                .set(MeetingRoom::getEquipment, room.getEquipment())
                .set(MeetingRoom::getOpenStart, room.getOpenStart())
                .set(MeetingRoom::getOpenEnd, room.getOpenEnd())
                .set(MeetingRoom::getNeedApproval, room.getNeedApproval())
                .set(MeetingRoom::getSortOrder, room.getSortOrder())
                .set(MeetingRoom::getRemark, room.getRemark()));
        if (changed == 0) {
            throw new BusinessException(201, "会议室不存在或已被删除");
        }
        return toVo(room, roomMapper.countBookings(room.getId()) > 0);
    }

    @Override
    @Transactional
    public MeetingRoomVo changeStatus(Long id, Integer status) {
        if (status == null || (status != STATUS_ENABLED && status != STATUS_DISABLED)) {
            throw new BusinessException(201, "会议室状态不合法");
        }
        MeetingRoom room = requireRoom(id);
        room.setStatus(status);
        if (roomMapper.updateById(room) == 0) {
            throw new BusinessException(201, "会议室不存在或已被删除");
        }
        return toVo(room, roomMapper.countBookings(id) > 0);
    }

    @Override
    @Transactional
    public void remove(Long id) {
        // 先锁会议室行再数预约：普通读后 delete 与并发 createForEvent 竞态时，
        // 可能删掉刚被订走（甚至已进入审批）的会议室，预约行指向不存在的房。
        // 预约侧建单入口同样走 lockRoom(FOR UPDATE)，两边在会议行上串行。
        MeetingRoom room = roomMapper.selectForUpdate(id);
        if (room == null) {
            throw new BusinessException(201, "会议室不存在");
        }
        if (roomMapper.countBookings(id) > 0) {
            throw new BusinessException(201, "该会议室已有预约记录，只能停用，不能删除");
        }
        roomMapper.deleteById(room.getId());
    }

    // ------------------------------------------------------------------
    // 校验与映射
    // ------------------------------------------------------------------

    private void validate(MeetingRoomSaveRequest request) {
        LocalTime openStart = request.getOpenStart();
        LocalTime openEnd = request.getOpenEnd();
        if ((openStart == null) != (openEnd == null)) {
            throw new BusinessException(201, "开放时段必须成对填写或都留空");
        }
        if (openStart != null && !openEnd.isAfter(openStart)) {
            throw new BusinessException(201, "开放结束时刻必须晚于开始时刻");
        }
        Integer needApproval = request.getNeedApproval();
        if (needApproval == null || (needApproval != 0 && needApproval != 1)) {
            throw new BusinessException(201, "是否需要审批不合法");
        }
    }

    /** 名称在存活记录内唯一（大小写与首尾空白的比较口径与 SysDept 同族：trim 后精确比较）。 */
    private void requireNameAvailable(String name, Long selfId) {
        String trimmed = name == null ? null : name.trim();
        if (!StringUtils.hasText(trimmed)) {
            throw new BusinessException(201, "会议室名称不能为空");
        }
        LambdaQueryWrapper<MeetingRoom> query = new LambdaQueryWrapper<MeetingRoom>()
                .eq(MeetingRoom::getName, trimmed);
        if (selfId != null) {
            query.ne(MeetingRoom::getId, selfId);
        }
        if (roomMapper.selectCount(query) > 0) {
            throw new BusinessException(201, "会议室名称已存在");
        }
    }

    private MeetingRoom requireRoom(Long id) {
        if (id == null) {
            throw new BusinessException(201, "会议室不存在");
        }
        MeetingRoom room = roomMapper.selectById(id);
        if (room == null) {
            throw new BusinessException(201, "会议室不存在");
        }
        return room;
    }

    private static void apply(MeetingRoom room, MeetingRoomSaveRequest request) {
        room.setName(request.getName().trim());
        room.setLocation(trimToNull(request.getLocation()));
        room.setCapacity(request.getCapacity());
        room.setEquipment(trimToNull(request.getEquipment()));
        room.setOpenStart(request.getOpenStart());
        room.setOpenEnd(request.getOpenEnd());
        room.setNeedApproval(request.getNeedApproval());
        room.setSortOrder(request.getSortOrder() == null ? 0 : request.getSortOrder());
        room.setRemark(trimToNull(request.getRemark()));
    }

    private List<MeetingRoomVo> toVos(List<MeetingRoom> rooms) {
        List<MeetingRoomVo> vos = new ArrayList<>(rooms.size());
        for (MeetingRoom room : rooms) {
            vos.add(toVo(room, roomMapper.countBookings(room.getId()) > 0));
        }
        return vos;
    }

    private static MeetingRoomVo toVo(MeetingRoom room, boolean hasBookings) {
        MeetingRoomVo vo = new MeetingRoomVo();
        vo.setId(room.getId());
        vo.setName(room.getName());
        vo.setLocation(room.getLocation());
        vo.setCapacity(room.getCapacity());
        vo.setEquipment(room.getEquipment());
        vo.setOpenStart(room.getOpenStart());
        vo.setOpenEnd(room.getOpenEnd());
        vo.setNeedApproval(room.getNeedApproval());
        vo.setStatus(room.getStatus());
        vo.setSortOrder(room.getSortOrder());
        vo.setRemark(room.getRemark());
        vo.setHasBookings(hasBookings);
        return vo;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
