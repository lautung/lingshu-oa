package com.lautung.lingshu.oa.monitor.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.monitor.OnlineSession;
import com.lautung.lingshu.oa.model.monitor.SessionTime;
import com.lautung.lingshu.oa.monitor.mapper.OnlineSessionUser;
import com.lautung.lingshu.oa.monitor.repository.OnlineSessionUserRepository;
import com.lautung.lingshu.oa.security.custom.AccountStatus;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.vo.monitor.OnlineSessionQueryVo;
import com.lautung.lingshu.oa.vo.monitor.OnlineSessionVo;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 在线用户列表的读侧（#353 切至 Sa-Token 原生在线会话）：会话来自 security 端口，
 * 失效口径按用户行现值与封禁态过滤（不存在/已删/停用/临时封禁直接不展示，键留给 Sa-Token 生命周期与 TTL 收尾）。
 */
@Service
public class OnlineSessionService {

    private final TokenSessionService tokenSessionService;

    private final OnlineSessionUserRepository userRepository;

    public OnlineSessionService(
            TokenSessionService tokenSessionService,
            OnlineSessionUserRepository userRepository) {
        this.tokenSessionService = tokenSessionService;
        this.userRepository = userRepository;
    }

    public Page<OnlineSessionVo> page(
            Long page,
            Long limit,
            OnlineSessionQueryVo queryVo,
            String currentSessionId) {
        Page<OnlineSessionVo> pageParam = PageWindow.of(page, limit);
        List<OnlineSessionVo> rows = liveSessions().stream()
                .filter(session -> matchesUsername(session, queryVo))
                .filter(loginTimeRange(queryVo))
                .sorted(Comparator.comparing(
                        OnlineSession::loginTime, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(OnlineSession::sessionId, Comparator.nullsLast(String::compareTo)))
                .map(session -> OnlineSessionVo.of(session, currentSessionId))
                .toList();
        pageParam.setTotal(rows.size());
        pageParam.setRecords(slice(rows, pageParam));
        return pageParam;
    }

    private List<OnlineSession> liveSessions() {
        List<OnlineSession> sessions = tokenSessionService.listOnlineSessions();
        if (sessions.isEmpty()) {
            return List.of();
        }
        List<Long> userIds = sessions.stream()
                .map(OnlineSession::userId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (userIds.isEmpty()) {
            return List.of();
        }
        Map<Long, OnlineSessionUser> users = userRepository.findByIds(userIds).stream()
                .collect(Collectors.toMap(OnlineSessionUser::getId, Function.identity()));
        return sessions.stream()
                .filter(session -> isLive(session, users.get(session.userId())))
                .toList();
    }

    private boolean isLive(OnlineSession session, OnlineSessionUser user) {
        return user != null
                && Objects.equals(0, user.getIsDeleted())
                && AccountStatus.isEnabled(user.getStatus())
                && !tokenSessionService.isDisabled(user.getId())
                && session.tokenVersion() == user.tokenVersionOrDefault();
    }

    private static boolean matchesUsername(OnlineSession session, OnlineSessionQueryVo queryVo) {
        if (queryVo == null || !StringUtils.hasText(queryVo.getUsername())) {
            return true;
        }
        String needle = queryVo.getUsername().trim().toLowerCase(Locale.ROOT);
        return session.username() != null
                && session.username().toLowerCase(Locale.ROOT).contains(needle);
    }

    /**
     * 登录时间闭区间：边界只解析一次（{@code yyyy-MM-dd HH:mm:ss}）。形状不合法的边界按
     * 未提供处理——契约只承诺这个格式，坏值不该放大成整页失败；登记里缺登录时间的行在有
     * 时间约束时不展示。
     */
    private static Predicate<OnlineSession> loginTimeRange(OnlineSessionQueryVo queryVo) {
        SessionTime begin = queryVo == null ? null : SessionTime.parse(queryVo.getBeginTime());
        SessionTime end = queryVo == null ? null : SessionTime.parse(queryVo.getEndTime());
        if (begin == null && end == null) {
            return session -> true;
        }
        return session -> {
            SessionTime loginTime = session.loginTime();
            if (loginTime == null) {
                return false;
            }
            if (begin != null && loginTime.compareTo(begin) < 0) {
                return false;
            }
            return end == null || loginTime.compareTo(end) <= 0;
        };
    }

    private static List<OnlineSessionVo> slice(List<OnlineSessionVo> rows, Page<OnlineSessionVo> page) {
        long from = Math.min(PageWindow.offset(page), rows.size());
        long to = Math.min(from + page.getSize(), rows.size());
        return rows.subList((int) from, (int) to);
    }
}
