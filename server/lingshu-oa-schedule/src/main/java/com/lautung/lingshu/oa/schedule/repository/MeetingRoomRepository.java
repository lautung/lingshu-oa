package com.lautung.lingshu.oa.schedule.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import com.lautung.lingshu.oa.schedule.mapper.MeetingRoomMapper;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 会议室持久化入口（#453，ADR 0086）：排序列表、名称判重、显式全字段更新、行锁与预约计数
 * 收在这里，service 不再构造 Wrapper。
 */
@Repository
public class MeetingRoomRepository extends CrudRepository<MeetingRoomMapper, MeetingRoom> {

    private static final int STATUS_ENABLED = 1;

    /** 全部会议室（含停用），按 sortOrder/id 升序。 */
    public List<MeetingRoom> listOrdered() {
        return baseMapper.selectList(new LambdaQueryWrapper<MeetingRoom>()
                .orderByAsc(MeetingRoom::getSortOrder)
                .orderByAsc(MeetingRoom::getId));
    }

    /** 启用会议室，按 sortOrder/id 升序。 */
    public List<MeetingRoom> listEnabledOrdered() {
        return baseMapper.selectList(new LambdaQueryWrapper<MeetingRoom>()
                .eq(MeetingRoom::getStatus, STATUS_ENABLED)
                .orderByAsc(MeetingRoom::getSortOrder)
                .orderByAsc(MeetingRoom::getId));
    }

    /** 名称是否已被占用；编辑时排除自身行。 */
    public boolean existsByName(String name, Long excludeId) {
        LambdaQueryWrapper<MeetingRoom> query = new LambdaQueryWrapper<MeetingRoom>()
                .eq(MeetingRoom::getName, name);
        if (excludeId != null) {
            query.ne(MeetingRoom::getId, excludeId);
        }
        Long count = baseMapper.selectCount(query);
        return count != null && count > 0;
    }

    /**
     * 锁住会议室行（{@code SELECT ... FOR UPDATE}）；不存在或已删返回空。
     * 调用方保证它是事务内首条 DB 查询。
     */
    public Optional<MeetingRoom> findForUpdate(Long id) {
        return Optional.ofNullable(baseMapper.selectForUpdate(id));
    }

    /** 显式 set 全部可编辑字段（支持把可空字段清空）；返回是否命中行。 */
    public boolean updateAllFields(MeetingRoom room) {
        int updated = baseMapper.update(null, new LambdaUpdateWrapper<MeetingRoom>()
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
        return updated > 0;
    }

    /** 该室是否有过未删的预约记录：有过则只停用不删除。 */
    public boolean hasBookings(Long roomId) {
        return baseMapper.countBookings(roomId) > 0;
    }

    /**
     * 批量查询有未删预约记录的会议室 id 集合（#507，与 {@link #hasBookings} 同口径）。
     * 空集合直接返回空表，不查库。
     */
    public Set<Long> listRoomIdsWithBookings(Collection<Long> roomIds) {
        if (roomIds == null || roomIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(baseMapper.selectRoomIdsWithBookings(roomIds));
    }
}
