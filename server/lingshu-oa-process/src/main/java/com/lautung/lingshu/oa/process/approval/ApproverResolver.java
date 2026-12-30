package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 按冻结规则解析当前组织的审批人（ADR 0069/0092）：冻结的是规则不是人，任务创建时按
 * 当前组织解析。解析不到显式失败（首节点=发起失败，中途=该次处理失败并指明节点），
 * 绝不静默生成无人任务、不跳过、不自动转管理员。
 *
 * <p>旧模板（sidecar 无自审策略）沿用 ADR 0069：部门负责人=发起人所在部门的直接
 * leader_user_id（只认启用、不逐级向上、自审保留）；角色/岗位=启用成员集合剔除申请人
 * （剔除后为空→解析失败）。新设计器的节点自审策略随 sidecar 冻结（#575）：
 * {@code DENY} 所有来源排除申请人；{@code ALLOW} 显式不排除；{@code TRANSFER} 排除后无人
 * 时改派到指定转交人。指定人员按稳定用户 id 解析，只认启用未删。
 *
 * <p>各来源均不要求发起人启用（#467）：发起人回读只认未删，停用发起人仍可解析。
 * 直派/候选的分叉按解析结果集合大小：解析成一人→直接指派，解析成多人→候选下发——
 * 不按来源类型（单人 ROLE/POST 同样直派）。解析结果按稳定顺序，多候选等待名单的顺序确定。
 *
 * <p>跨表小读经 {@link ProcessOrgReadRepository}（XML 每条显式存活过滤，ADR 0050/0086）。
 */
@Component
public class ApproverResolver {

    private static final Logger log = LoggerFactory.getLogger(ApproverResolver.class);

    private final ProcessOrgReadRepository orgReadRepository;

    public ApproverResolver(ProcessOrgReadRepository orgReadRepository) {
        this.orgReadRepository = orgReadRepository;
    }

    /** 解析结果：解析成一人（candidate=false，直接指派）或多人候选集合（candidate=true），按集合大小分叉。 */
    public record ResolvedApprovers(List<String> usernames, boolean candidate) {

        public static ResolvedApprovers assignee(String username) {
            return new ResolvedApprovers(List.of(username), false);
        }

        public static ResolvedApprovers candidates(List<String> usernames) {
            return new ResolvedApprovers(List.copyOf(usernames), true);
        }
    }

    public ResolvedApprovers resolve(ApproverSidecar.SidecarRule rule, String initiatorUsername) {
        return resolve(rule, initiatorUsername, null);
    }

    /**
     * 解析审批人；原部门/目标部门负责人来源（#595）需要发起时冻结的条件字段快照取部门标识，
     * 负责人仍在任务创建时按当前组织解析。其余来源不使用快照。
     */
    public ResolvedApprovers resolve(ApproverSidecar.SidecarRule rule, String initiatorUsername,
                                     ConditionSnapshot snapshot) {
        ApproverSourceType sourceType = ApproverSourceType.of(rule.sourceType());
        if (sourceType == null) {
            fail(rule, null, "sidecar 来源类型无效：" + rule.sourceType());
        }
        List<String> raw = switch (sourceType) {
            case USER -> resolveUser(rule);
            case DEPT_LEADER -> resolveDeptLeader(rule, initiatorUsername);
            case OLD_DEPT_LEADER, NEW_DEPT_LEADER ->
                    resolveBusinessDeptLeader(rule, sourceType, snapshot);
            case ROLE -> resolveMembers(rule, ApproverSourceType.ROLE, roleAlive(rule));
            case POST -> resolveMembers(rule, ApproverSourceType.POST, postAlive(rule));
        };
        List<String> usernames = applySelfApproval(rule, sourceType, raw, initiatorUsername);
        if (usernames.size() == 1) {
            return ResolvedApprovers.assignee(usernames.get(0));
        }
        return ResolvedApprovers.candidates(usernames);
    }

    /** 指定人员：按稳定用户 id 取启用未删用户名；不存在/停用视为解析失败。 */
    private List<String> resolveUser(ApproverSidecar.SidecarRule rule) {
        if (rule.targetId() == null) {
            fail(rule, ApproverSourceType.USER, "缺少指定人员目标");
        }
        String username = orgReadRepository.findEnabledUsernameById(rule.targetId()).orElse(null);
        if (username == null) {
            fail(rule, ApproverSourceType.USER, "指定人员不存在或已停用");
        }
        return new ArrayList<>(List.of(username));
    }

    /** 部门负责人：发起人所在部门的直接 leader_user_id，只认启用、不逐级向上。 */
    private List<String> resolveDeptLeader(ApproverSidecar.SidecarRule rule, String initiatorUsername) {
        if (!StringUtils.hasText(initiatorUsername)) {
            fail(rule, ApproverSourceType.DEPT_LEADER, "发起人缺失");
        }
        // 停用发起人仍可解析部门负责人（#467）：只认未删，不要求发起人启用，与 ROLE/POST
        // 及 ApproverTaskAssigner 的发起人回读口径一致。
        SysUser initiator = orgReadRepository.findAliveUserByUsername(initiatorUsername).orElse(null);
        if (initiator == null) {
            fail(rule, ApproverSourceType.DEPT_LEADER, "发起人不存在");
        }
        Long deptId = initiator.getDeptId();
        if (deptId == null) {
            fail(rule, ApproverSourceType.DEPT_LEADER, "发起人没有所属部门");
        }
        SysDept dept = orgReadRepository.findEnabledDeptById(deptId).orElse(null);
        if (dept == null) {
            fail(rule, ApproverSourceType.DEPT_LEADER, "发起人所在部门不存在或已停用");
        }
        Long leaderUserId = dept.getLeaderUserId();
        if (leaderUserId == null) {
            fail(rule, ApproverSourceType.DEPT_LEADER, "部门没有负责人");
        }
        String leader = orgReadRepository.findEnabledUsernameById(leaderUserId).orElse(null);
        if (leader == null) {
            // 负责人停用或删除视为无负责人（ADR 0069），修好组织后重试。
            fail(rule, ApproverSourceType.DEPT_LEADER, "部门负责人不存在或已停用");
        }
        return new ArrayList<>(List.of(leader));
    }

    /**
     * 原部门/目标部门负责人（#595）：部门标识取发起时冻结的条件字段快照（员工原部门/目标部门），
     * 负责人按任务创建时的当前组织解析（只认启用、不逐级向上）。
     */
    private List<String> resolveBusinessDeptLeader(
            ApproverSidecar.SidecarRule rule,
            ApproverSourceType sourceType,
            ConditionSnapshot snapshot) {
        if (snapshot == null) {
            fail(rule, sourceType, "缺少条件字段快照");
        }
        ConditionSnapshot.Field field = snapshot.field(sourceType.deptField()).orElse(null);
        if (field == null || field.value() == null) {
            fail(rule, sourceType, "缺少" + sourceType.label() + "对应部门");
        }
        Long deptId = parseDeptId(field.value());
        if (deptId == null) {
            fail(rule, sourceType, "部门标识无效");
        }
        SysDept dept = orgReadRepository.findEnabledDeptById(deptId).orElse(null);
        if (dept == null) {
            fail(rule, sourceType, "部门不存在或已停用");
        }
        Long leaderUserId = dept.getLeaderUserId();
        if (leaderUserId == null) {
            fail(rule, sourceType, "部门没有负责人");
        }
        String leader = orgReadRepository.findEnabledUsernameById(leaderUserId).orElse(null);
        if (leader == null) {
            // 负责人停用或删除视为无负责人（ADR 0069），修好组织后重试。
            fail(rule, sourceType, "部门负责人不存在或已停用");
        }
        return new ArrayList<>(List.of(leader));
    }

    private static Long parseDeptId(Object value) {
        String text = String.valueOf(value).trim();
        try {
            long id = Long.parseLong(text);
            return id <= 0 ? null : id;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    /** 角色/岗位：启用成员集合（不在这里剔除申请人，自审策略统一在 applySelfApproval 处理）。 */
    private List<String> resolveMembers(
            ApproverSidecar.SidecarRule rule,
            ApproverSourceType sourceType,
            Integer targetAlive) {
        if (targetAlive == null || targetAlive == 0) {
            fail(rule, sourceType, missingTargetReason(sourceType));
        }
        List<String> members = sourceType == ApproverSourceType.ROLE
                ? orgReadRepository.listRoleMemberUsernames(rule.targetId())
                : orgReadRepository.listPostMemberUsernames(rule.targetId());
        if (members.isEmpty()) {
            fail(rule, sourceType, "没有启用成员");
        }
        return new ArrayList<>(new LinkedHashSet<>(members));
    }

    /**
     * 按冻结的自审策略过滤原始解析集合：
     * 旧模板（无策略）沿用 ADR 0069——部门负责人保留申请人，其余来源剔除申请人；
     * 新节点 DENY 全部来源排除申请人；ALLOW 显式不排除；TRANSFER 排除后无人时改派转交人。
     */
    private List<String> applySelfApproval(
            ApproverSidecar.SidecarRule rule,
            ApproverSourceType sourceType,
            List<String> raw,
            String initiatorUsername) {
        String rawMode = rule.selfApprovalMode();
        if (rawMode == null) {
            if (sourceType.isDeptLeaderSource()) {
                return raw;
            }
            return removeApplicant(rule, sourceType, raw, initiatorUsername);
        }
        SelfApprovalMode mode = SelfApprovalMode.of(rawMode);
        if (mode == null) {
            fail(rule, sourceType, "sidecar 自审策略无效：" + rawMode);
        }
        return switch (mode) {
            case ALLOW -> raw;
            case DENY -> removeApplicant(rule, sourceType, raw, initiatorUsername);
            case TRANSFER -> {
                List<String> remaining = removeWithoutFailing(raw, initiatorUsername);
                if (!remaining.isEmpty()) {
                    yield remaining;
                }
                yield transferTo(rule, sourceType, initiatorUsername);
            }
        };
    }

    private List<String> removeApplicant(
            ApproverSidecar.SidecarRule rule,
            ApproverSourceType sourceType,
            List<String> raw,
            String initiatorUsername) {
        List<String> remaining = removeWithoutFailing(raw, initiatorUsername);
        if (remaining.isEmpty()) {
            fail(rule, sourceType, sourceType == ApproverSourceType.ROLE
                    || sourceType == ApproverSourceType.POST
                    ? "成员剔除申请人后无人可审" : "排除申请人后无人可审");
        }
        return remaining;
    }

    private static List<String> removeWithoutFailing(List<String> raw, String initiatorUsername) {
        List<String> remaining = new ArrayList<>(raw.size());
        for (String username : raw) {
            if (!username.equals(initiatorUsername)) {
                remaining.add(username);
            }
        }
        return remaining;
    }

    /** 自审冲突改派：转交人必须存在且启用，且不能仍是申请人本人（视为无人可审）。 */
    private List<String> transferTo(
            ApproverSidecar.SidecarRule rule,
            ApproverSourceType sourceType,
            String initiatorUsername) {
        if (rule.transferUser() == null) {
            fail(rule, sourceType, "缺少转交人");
        }
        String transferUsername = orgReadRepository.findEnabledUsernameById(rule.transferUser()).orElse(null);
        if (transferUsername == null) {
            fail(rule, sourceType, "转交人不存在或已停用");
        }
        if (transferUsername.equals(initiatorUsername)) {
            fail(rule, sourceType, "转交人不能是申请人");
        }
        return List.of(transferUsername);
    }

    private Integer roleAlive(ApproverSidecar.SidecarRule rule) {
        if (rule.targetId() == null) {
            return null;
        }
        return orgReadRepository.countAliveRole(rule.targetId());
    }

    /** 目标缺失的排查原因：sys_role 无停用档（只有 is_deleted），「已停用」只对岗位成立（ADR 0043 口径精神）。 */
    private static String missingTargetReason(ApproverSourceType sourceType) {
        return sourceType == ApproverSourceType.ROLE ? "角色不存在" : "岗位不存在或已停用";
    }

    private Integer postAlive(ApproverSidecar.SidecarRule rule) {
        if (rule.targetId() == null) {
            return null;
        }
        return orgReadRepository.countEnabledPost(rule.targetId());
    }

    /** 失败文案（ADR 0069）：并行路径节点（#600）用节点名称定位；其余用步序或节点 id，都指明来源。 */
    private static String failureMessage(ApproverSidecar.SidecarRule rule, ApproverSourceType sourceType) {
        String label = sourceType == null ? "未知来源" : sourceType.label();
        if (StringUtils.hasText(rule.nodeName())) {
            return "审批节点[" + rule.nodeName() + "]审批人无法解析（" + label + "）";
        }
        return rule.order() >= 1
                ? "第 " + rule.order() + " 步审批人无法解析（" + label + "）"
                : "审批节点[" + rule.taskDefinitionKey() + "]审批人无法解析（" + label + "）";
    }

    /** 命名失败：对外文案逐字按 ADR 0069；内部原因进结构化日志供排查组织数据缺口。 */
    private void fail(ApproverSidecar.SidecarRule rule, ApproverSourceType sourceType, String reason) {
        log.warn("审批人解析失败 sourceType={} ruleTargetId={} order={} reason={}",
                sourceType, rule.targetId(), rule.order(), reason);
        throw new BusinessException(201, failureMessage(rule, sourceType));
    }
}
