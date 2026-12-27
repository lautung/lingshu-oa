package com.lautung.lingshu.oa.schedule.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import com.lautung.lingshu.oa.schedule.repository.MeetingRoomRepository;
import com.lautung.lingshu.oa.schedule.service.MeetingRoomService;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomUpdateRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomVo;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 会议室主数据实现（#389，ADR 0080 §3）。
 *
 * <p>名称在存活记录内唯一由数据库唯一索引兜底（V155 {@code meeting_room.active_name} 生成列 +
 * {@code uk_meeting_room_active_name}），服务层保留前置查重并把并发冲突的
 * {@link DuplicateKeyException} 翻译为命名 201「会议室名称已存在」；开放时段成对且同日有序、
 * 是否需要审批 0/1 仍在服务层校验。停用后不自动取消既有预约；有过历史预约的会议室删除直接
 * 201 拒绝（只停用）。
 */
@Service
public class MeetingRoomServiceImpl implements MeetingRoomService {

    private static final int STATUS_ENABLED = 1;
    private static final int STATUS_DISABLED = 0;

    private final MeetingRoomRepository roomRepository;

    public MeetingRoomServiceImpl(MeetingRoomRepository roomRepository) {
        this.roomRepository = roomRepository;
    }

    @Override
    public List<MeetingRoomVo> list() {
        return toVos(roomRepository.listOrdered());
    }

    @Override
    public List<MeetingRoomVo> listEnabled() {
        return toVos(roomRepository.listEnabledOrdered());
    }

    @Override
    @Transactional
    public MeetingRoomVo save(MeetingRoomSaveRequest request) {
        validate(request);
        requireNameAvailable(request.getName(), null);
        MeetingRoom room = new MeetingRoom();
        apply(room, request);
        room.setStatus(STATUS_ENABLED);
        try {
            roomRepository.save(room);
        } catch (DuplicateKeyException duplicate) {
            // 唯一索引 uk_meeting_room_active_name 兜底并发同名（#510）。
            throw new BusinessException(201, "会议室名称已存在");
        }
        return toVo(room, false);
    }

    @Override
    @Transactional
    public MeetingRoomVo update(MeetingRoomUpdateRequest request) {
        // 静态载荷校验先于任何 DB 读取/行锁（#510，ADR 0033）。
        validate(request);
        MeetingRoom room = requireRoom(request.getId());
        requireNameAvailable(request.getName(), request.getId());
        apply(room, request);
        // 显式 set（#398）：updateById 的 NOT_NULL 策略会跳过 null，前端把开放时段/位置/备注
        // 清空后仍保留旧值——「全天开放」就永远改不回来。0 行即并发删了这条会议室。
        boolean updated;
        try {
            updated = roomRepository.updateAllFields(room);
        } catch (DuplicateKeyException duplicate) {
            // 并发改名为同一条存活会议室名称（#510）：与创建同文案。
            throw new BusinessException(201, "会议室名称已存在");
        }
        if (!updated) {
            throw new BusinessException(201, "会议室不存在或已被删除");
        }
        return toVo(room, roomRepository.hasBookings(room.getId()));
    }

    @Override
    @Transactional
    public MeetingRoomVo changeStatus(Long id, Integer status) {
        if (status == null || (status != STATUS_ENABLED && status != STATUS_DISABLED)) {
            throw new BusinessException(201, "会议室状态不合法");
        }
        MeetingRoom room = requireRoom(id);
        room.setStatus(status);
        if (!roomRepository.updateById(room)) {
            throw new BusinessException(201, "会议室不存在或已被删除");
        }
        return toVo(room, roomRepository.hasBookings(id));
    }

    @Override
    @Transactional
    public void remove(Long id) {
        // 先锁会议室行再数预约：普通读后 delete 与并发 createForEvent 竞态时，
        // 可能删掉刚被订走（甚至已进入审批）的会议室，预约行指向不存在的房。
        // 预约侧建单入口同样走 lockRoom(FOR UPDATE)，两边在会议行上串行。
        MeetingRoom room = roomRepository.findForUpdate(id).orElse(null);
        if (room == null) {
            throw new BusinessException(201, "会议室不存在");
        }
        if (roomRepository.hasBookings(id)) {
            throw new BusinessException(201, "该会议室已有预约记录，只能停用，不能删除");
        }
        roomRepository.removeById(room.getId());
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
        if (roomRepository.existsByName(trimmed, selfId)) {
            throw new BusinessException(201, "会议室名称已存在");
        }
    }

    private MeetingRoom requireRoom(Long id) {
        if (id == null) {
            throw new BusinessException(201, "会议室不存在");
        }
        MeetingRoom room = roomRepository.getById(id);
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
        if (rooms.isEmpty()) {
            return List.of();
        }
        // 一次批量取回有预约记录的会议室 id（#507）：逐室 hasBookings 会随会议室数放大成 N 次查询。
        Set<Long> bookedRoomIds = roomRepository.listRoomIdsWithBookings(
                rooms.stream().map(MeetingRoom::getId).toList());
        List<MeetingRoomVo> vos = new ArrayList<>(rooms.size());
        for (MeetingRoom room : rooms) {
            vos.add(toVo(room, bookedRoomIds.contains(room.getId())));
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
