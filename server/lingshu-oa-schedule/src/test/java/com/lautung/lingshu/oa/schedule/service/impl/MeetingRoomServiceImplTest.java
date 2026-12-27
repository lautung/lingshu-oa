package com.lautung.lingshu.oa.schedule.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import com.lautung.lingshu.oa.schedule.repository.MeetingRoomRepository;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomUpdateRequest;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** #510（中 60）：会议室名称唯一索引冲突翻译为既有命名 201，不落全局 500。 */
class MeetingRoomServiceImplTest {

    private final MeetingRoomRepository roomRepository = mock(MeetingRoomRepository.class);

    private final MeetingRoomServiceImpl service = new MeetingRoomServiceImpl(roomRepository);

    @Test
    void saveTranslatesDuplicateActiveNameConflictToNamed201() {
        MeetingRoomSaveRequest request = saveRequest("并发同名厅");
        when(roomRepository.existsByName("并发同名厅", null)).thenReturn(false);
        when(roomRepository.save(any(MeetingRoom.class)))
                .thenThrow(new DuplicateKeyException("uk_meeting_room_active_name"));

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.save(request));

        assertEquals(201, rejection.getCode());
        assertEquals("会议室名称已存在", rejection.getMessage());
    }

    @Test
    void updateTranslatesDuplicateActiveNameConflictToNamed201() {
        MeetingRoom existing = new MeetingRoom();
        existing.setId(7L);
        existing.setName("旧名称");
        when(roomRepository.getById(7L)).thenReturn(existing);
        when(roomRepository.existsByName("并发改名厅", 7L)).thenReturn(false);
        when(roomRepository.updateAllFields(any(MeetingRoom.class)))
                .thenThrow(new DuplicateKeyException("uk_meeting_room_active_name"));

        MeetingRoomUpdateRequest request = new MeetingRoomUpdateRequest();
        request.setId(7L);
        request.setName("并发改名厅");
        request.setCapacity(6);
        request.setNeedApproval(0);

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.update(request));

        assertEquals(201, rejection.getCode());
        assertEquals("会议室名称已存在", rejection.getMessage());
    }

    private static MeetingRoomSaveRequest saveRequest(String name) {
        MeetingRoomSaveRequest request = new MeetingRoomSaveRequest();
        request.setName(name);
        request.setCapacity(6);
        request.setNeedApproval(0);
        return request;
    }
}
