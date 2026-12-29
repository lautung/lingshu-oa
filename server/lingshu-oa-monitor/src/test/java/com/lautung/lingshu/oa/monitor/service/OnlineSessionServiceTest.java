package com.lautung.lingshu.oa.monitor.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.monitor.OnlineSession;
import com.lautung.lingshu.oa.model.monitor.SessionTime;
import com.lautung.lingshu.oa.monitor.mapper.OnlineSessionUser;
import com.lautung.lingshu.oa.monitor.repository.OnlineSessionUserRepository;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.vo.monitor.OnlineSessionQueryVo;
import com.lautung.lingshu.oa.vo.monitor.OnlineSessionVo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OnlineSessionServiceTest {

    private final TokenSessionService tokenSessionService = mock(TokenSessionService.class);
    private final OnlineSessionUserRepository userRepository = mock(OnlineSessionUserRepository.class);
    private final OnlineSessionService service = new OnlineSessionService(tokenSessionService, userRepository);

    @Test
    void returnsEmptyPageWithoutQueryingMapperWhenNoOnlineSessionsExist() {
        when(tokenSessionService.listOnlineSessions()).thenReturn(List.of());

        Page<OnlineSessionVo> page = service.page(1L, 10L, new OnlineSessionQueryVo(), "s1");

        assertEquals(0L, page.getTotal());
        assertTrue(page.getRecords().isEmpty());
        verifyNoInteractions(userRepository);
    }

    @Test
    void filtersDeletedAndDisabledUsersSortsByLoginTimeDescAndMarksCurrent() {
        OnlineSession activeOlder = new OnlineSession(
                "s1", 1L, "admin", "管理员",
                SessionTime.parse("2026-06-01 08:00:00"), "10.0.0.1", "Chrome", "Windows",
                SessionTime.parse("2026-06-01 08:05:00"));
        OnlineSession activeNewer = new OnlineSession(
                "s2", 2L, "alice", "爱丽丝",
                SessionTime.parse("2026-06-01 09:00:00"), "10.0.0.2", "Safari", "macOS",
                SessionTime.parse("2026-06-01 09:05:00"));
        OnlineSession disabledUser = new OnlineSession(
                "s3", 3L, "bob", "鲍勃",
                SessionTime.parse("2026-06-01 10:00:00"), "10.0.0.3", "Chrome", "Linux",
                SessionTime.parse("2026-06-01 10:05:00"));
        OnlineSession deletedUser = new OnlineSession(
                "s4", 4L, "carol", "卡罗尔",
                SessionTime.parse("2026-06-01 11:00:00"), "10.0.0.4", "Chrome", "Linux",
                SessionTime.parse("2026-06-01 11:05:00"));
        OnlineSession bannedUser = new OnlineSession(
                "s5", 5L, "dave", "大卫",
                SessionTime.parse("2026-06-01 12:00:00"), "10.0.0.5", "Chrome", "Linux",
                SessionTime.parse("2026-06-01 12:05:00"));
        OnlineSession staleVersionUser = new OnlineSession(
                "s6", 6L, "eve", "夏娃",
                SessionTime.parse("2026-06-01 13:00:00"), "10.0.0.6", "Chrome", "Linux",
                SessionTime.parse("2026-06-01 13:05:00"), 0L);
        OnlineSession outOfRangePositiveStatusUser = new OnlineSession(
                "s7", 7L, "frank", "弗兰克",
                SessionTime.parse("2026-06-01 14:00:00"), "10.0.0.7", "Chrome", "Linux",
                SessionTime.parse("2026-06-01 14:05:00"), 0L);
        OnlineSession outOfRangeNegativeStatusUser = new OnlineSession(
                "s8", 8L, "grace", "格蕾丝",
                SessionTime.parse("2026-06-01 15:00:00"), "10.0.0.8", "Chrome", "Linux",
                SessionTime.parse("2026-06-01 15:05:00"), 0L);

        when(tokenSessionService.listOnlineSessions())
                .thenReturn(List.of(activeOlder, activeNewer, disabledUser, deletedUser, bannedUser,
                        staleVersionUser, outOfRangePositiveStatusUser, outOfRangeNegativeStatusUser));
        when(tokenSessionService.isDisabled(5L)).thenReturn(true);
        when(userRepository.findByIds(anyCollection())).thenReturn(List.of(
                user(1L, 0, 1, 0L),
                user(2L, 0, 1, 0L),
                user(3L, 0, 0, 0L),
                user(4L, 1, 1, 0L),
                user(5L, 0, 1, 0L),
                user(6L, 0, 1, 1L),
                user(7L, 0, 2, 0L),
                user(8L, 0, -1, 0L)));

        Page<OnlineSessionVo> page = service.page(1L, 10L, new OnlineSessionQueryVo(), "s2");

        assertEquals(2L, page.getTotal());
        assertEquals("s2", page.getRecords().get(0).getSessionId());
        assertTrue(page.getRecords().get(0).isCurrent());
        assertEquals("s1", page.getRecords().get(1).getSessionId());
        assertFalse(page.getRecords().get(1).isCurrent());
    }

    @Test
    void sortsSameSecondLoginTimesDeterministicallyBySessionId() {
        SessionTime sameSecond = SessionTime.parse("2026-06-01 09:00:00");
        OnlineSession sessionC = new OnlineSession(
                "s-c", 1L, "u1", "用户1", sameSecond, "10.0.0.1", "Chrome", "Windows", sameSecond);
        OnlineSession sessionA = new OnlineSession(
                "s-a", 1L, "u1", "用户1", sameSecond, "10.0.0.1", "Chrome", "Windows", sameSecond);
        OnlineSession sessionB = new OnlineSession(
                "s-b", 1L, "u1", "用户1", sameSecond, "10.0.0.1", "Chrome", "Windows", sameSecond);
        OnlineSession nullTimeB = new OnlineSession(
                "s-null-b", 1L, "u1", "用户1", null, "10.0.0.1", "Chrome", "Windows", null);
        OnlineSession nullTimeA = new OnlineSession(
                "s-null-a", 1L, "u1", "用户1", null, "10.0.0.1", "Chrome", "Windows", null);

        when(tokenSessionService.listOnlineSessions())
                .thenReturn(List.of(nullTimeB, sessionC, sessionA, nullTimeA, sessionB));
        when(userRepository.findByIds(anyCollection())).thenReturn(List.of(user(1L, 0, 1, 0L)));

        Page<OnlineSessionVo> page = service.page(1L, 10L, new OnlineSessionQueryVo(), "s-a");

        assertEquals(
                List.of("s-a", "s-b", "s-c", "s-null-a", "s-null-b"),
                page.getRecords().stream().map(OnlineSessionVo::getSessionId).toList());
    }

    private static OnlineSessionUser user(Long id, int isDeleted, int status, long tokenVersion) {
        OnlineSessionUser user = new OnlineSessionUser();
        user.setId(id);
        user.setIsDeleted(isDeleted);
        user.setStatus(status);
        user.setTokenVersion(tokenVersion);
        return user;
    }
}
