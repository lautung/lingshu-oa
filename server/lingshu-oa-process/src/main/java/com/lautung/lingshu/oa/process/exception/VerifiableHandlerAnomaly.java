package com.lautung.lingshu.oa.process.exception;

import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.approval.ApprovalEngine;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.function.Function;

/**
 * 可核实处理人异常（#602）：审批异常清单投影与受限改派校验共用的唯一判定。
 * 仅账号停用/人员不存在/候选人均不可用时返回异常，正常处理人返回 null。
 */
public record VerifiableHandlerAnomaly(
        String type, String reason, Long userId, String username, String displayName) {

    public static final String TYPE_HANDLER_DISABLED = "HANDLER_DISABLED";
    public static final String TYPE_HANDLER_MISSING = "HANDLER_MISSING";
    public static final String TYPE_HANDLER_UNAVAILABLE = "HANDLER_UNAVAILABLE";

    public static final String REASON_HANDLER_DISABLED = "处理人账号已停用";
    public static final String REASON_HANDLER_MISSING = "处理人不存在";
    public static final String REASON_HANDLER_UNAVAILABLE = "任务无人可审";

    /** 引擎任务处理人异常判定：优先看 assignee，否则要求候选人中至少一人启用。 */
    public static VerifiableHandlerAnomaly ofEngineTask(
            ApprovalEngine.CurrentTask task, Function<String, SysUser> userByUsername) {
        if (StringUtils.hasText(task.assignee())) {
            String assignee = task.assignee();
            return ofAssignee(assignee, userByUsername.apply(assignee));
        }
        List<String> candidates = task.candidates() == null ? List.of() : task.candidates();
        if (candidates.isEmpty()) {
            return new VerifiableHandlerAnomaly(
                    TYPE_HANDLER_UNAVAILABLE, REASON_HANDLER_UNAVAILABLE, null, null, null);
        }
        VerifiableHandlerAnomaly firstInactive = null;
        String firstUsername = null;
        for (String candidate : candidates) {
            if (!StringUtils.hasText(candidate)) {
                continue;
            }
            if (firstUsername == null) {
                firstUsername = candidate;
            }
            SysUser user = userByUsername.apply(candidate);
            if (user != null && isEnabled(user)) {
                return null;
            }
            if (user != null && firstInactive == null) {
                firstInactive = disabled(candidate, user);
            }
        }
        if (firstInactive != null) {
            return firstInactive;
        }
        return new VerifiableHandlerAnomaly(
                TYPE_HANDLER_MISSING, REASON_HANDLER_MISSING, null, firstUsername, firstUsername);
    }

    /** 未决加签任务处理人异常判定（按 assigneeId 已取到用户，可空）。 */
    public static VerifiableHandlerAnomaly ofSignTask(Long assigneeId, SysUser user) {
        if (user == null) {
            String fallback = assigneeId == null ? null : String.valueOf(assigneeId);
            return new VerifiableHandlerAnomaly(
                    TYPE_HANDLER_MISSING, REASON_HANDLER_MISSING, assigneeId, null, fallback);
        }
        if (!isEnabled(user)) {
            return disabled(user.getUsername(), user);
        }
        return null;
    }

    private static VerifiableHandlerAnomaly ofAssignee(String username, SysUser user) {
        if (user == null) {
            return new VerifiableHandlerAnomaly(
                    TYPE_HANDLER_MISSING, REASON_HANDLER_MISSING, null, username, username);
        }
        if (!isEnabled(user)) {
            return disabled(username, user);
        }
        return null;
    }

    private static VerifiableHandlerAnomaly disabled(String username, SysUser user) {
        return new VerifiableHandlerAnomaly(
                TYPE_HANDLER_DISABLED, REASON_HANDLER_DISABLED, user.getId(), username,
                displayName(user));
    }

    private static boolean isEnabled(SysUser user) {
        return Integer.valueOf(1).equals(user.getStatus());
    }

    private static String displayName(SysUser user) {
        if (user == null) {
            return null;
        }
        if (StringUtils.hasText(user.getName())) {
            return user.getName();
        }
        return StringUtils.hasText(user.getUsername()) ? user.getUsername() : null;
    }
}
