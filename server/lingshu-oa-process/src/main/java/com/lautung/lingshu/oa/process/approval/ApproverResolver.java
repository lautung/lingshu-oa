package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 按冻结规则解析当前组织的审批人（ADR 0069）：冻结的是规则不是人，任务创建时按
 * 当前组织解析。解析不到显式失败（首节点=发起失败，中途=该次处理失败并指明节点），
 * 绝不静默生成无人任务、不跳过、不自动转管理员。
 *
 * <p>语义逐条对齐 ADR 0069：部门负责人=发起人所在部门的直接 leader_user_id（只认启用、
 * 不逐级向上、自审保留）；角色/岗位=启用成员集合剔除申请人（剔除后为空→解析失败）。
 * 各来源均不要求发起人启用（#467）：发起人回读只认未删，停用发起人仍可解析。
 * 直派/候选的分叉按解析结果集合大小：解析成一人→直接指派，解析成多人→候选下发——
 * 不按来源类型（单人 ROLE/POST 同样直派）。解析结果按用户名排序，多候选等待名单的顺序确定。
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
        ApproverSourceType sourceType = ApproverSourceType.of(rule.sourceType());
        if (sourceType == null) {
            fail(rule, null, "sidecar 来源类型无效：" + rule.sourceType());
        }
        return switch (sourceType) {
            case DEPT_LEADER -> resolveDeptLeader(rule, initiatorUsername);
            case ROLE -> resolveMembers(rule, initiatorUsername, ApproverSourceType.ROLE, roleAlive(rule));
            case POST -> resolveMembers(rule, initiatorUsername, ApproverSourceType.POST, postAlive(rule));
        };
    }

    /** 部门负责人：发起人所在部门的直接 leader_user_id，只认启用、不逐级向上、自审保留。 */
    private ResolvedApprovers resolveDeptLeader(ApproverSidecar.SidecarRule rule, String initiatorUsername) {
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
        // 部门负责人就是申请人时保留自审：组织里没有上级数据，硬失败会让负责人无法提交任何申请。
        return ResolvedApprovers.assignee(leader);
    }

    /** 角色/岗位：启用成员集合剔除申请人；剔除后为空→解析失败（自审回避）。 */
    private ResolvedApprovers resolveMembers(
            ApproverSidecar.SidecarRule rule,
            String initiatorUsername,
            ApproverSourceType sourceType,
            Integer targetAlive) {
        if (targetAlive == null || targetAlive == 0) {
            fail(rule, sourceType, missingTargetReason(sourceType));
        }
        List<String> members = sourceType == ApproverSourceType.ROLE
                ? orgReadRepository.listRoleMemberUsernames(rule.targetId())
                : orgReadRepository.listPostMemberUsernames(rule.targetId());
        Set<String> candidates = new LinkedHashSet<>(members);
        candidates.remove(initiatorUsername);
        if (candidates.isEmpty()) {
            fail(rule, sourceType, "成员剔除申请人后无人可审");
        }
        // ADR 0069 字面：按解析人数分叉——解析成一人直接指派，解析成多人才按候选下发。
        return candidates.size() == 1
                ? ResolvedApprovers.assignee(candidates.iterator().next())
                : ResolvedApprovers.candidates(List.copyOf(candidates));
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

    /** 失败文案（ADR 0069）：有步序用「第 N 步」，缺步序退回节点 id，都指明来源。 */
    private static String failureMessage(ApproverSidecar.SidecarRule rule, ApproverSourceType sourceType) {
        String label = sourceType == null ? "未知来源" : sourceType.label();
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
