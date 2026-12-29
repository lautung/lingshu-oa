package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 审批人解析纯规则单测（#467）：部门负责人解析按用户存活性回读发起人（不要求发起人启用），
 * 与 ROLE/POST 及任务创建指派口径一致。
 */
class ApproverResolverTest {

    private final ProcessOrgReadRepository orgReadRepository = mock(ProcessOrgReadRepository.class);
    private final ApproverResolver resolver = new ApproverResolver(orgReadRepository);

    @Test
    void deptLeaderResolvesForDisabledInitiatorThroughAliveLookup() {
        SysUser initiator = new SysUser();
        initiator.setId(4L);
        initiator.setDeptId(801L);
        SysDept dept = new SysDept();
        dept.setId(801L);
        dept.setLeaderUserId(3L);
        when(orgReadRepository.findAliveUserByUsername("lisi")).thenReturn(Optional.of(initiator));
        when(orgReadRepository.findEnabledDeptById(801L)).thenReturn(Optional.of(dept));
        when(orgReadRepository.findEnabledUsernameById(3L)).thenReturn(Optional.of("zhangsan"));

        ApproverResolver.ResolvedApprovers resolved = resolver.resolve(deptRule(), "lisi");

        assertFalse(resolved.candidate(), "部门负责人解析成一人直接指派");
        assertEquals(java.util.List.of("zhangsan"), resolved.usernames());
    }

    @Test
    void deptLeaderFailsWhenInitiatorIsMissing() {
        when(orgReadRepository.findAliveUserByUsername("ghost")).thenReturn(Optional.empty());

        BusinessException failure = assertThrows(BusinessException.class,
                () -> resolver.resolve(deptRule(), "ghost"));
        assertEquals("第 1 步审批人无法解析（部门负责人）", failure.getMessage());
    }

    @Test
    void userSourceResolvesEnabledUserById() {
        when(orgReadRepository.findEnabledUsernameById(3L)).thenReturn(Optional.of("zhangsan"));

        ApproverResolver.ResolvedApprovers resolved =
                resolver.resolve(rule("USER", 3L, "DENY", null), "lisi");

        assertFalse(resolved.candidate());
        assertEquals(List.of("zhangsan"), resolved.usernames());
    }

    @Test
    void userSourceFailsWhenTargetIsMissingOrDisabled() {
        when(orgReadRepository.findEnabledUsernameById(3L)).thenReturn(Optional.empty());

        BusinessException failure = assertThrows(BusinessException.class,
                () -> resolver.resolve(rule("USER", 3L, "DENY", null), "lisi"));
        assertEquals("第 1 步审批人无法解析（指定人员）", failure.getMessage());
    }

    @Test
    void newDesignDeniesSelfApprovalForDeptLeaderAndTransferWhenConflicted() {
        orgLeaderIsApplicant();
        when(orgReadRepository.findEnabledUsernameById(4L)).thenReturn(Optional.of("lisi"));

        BusinessException denied = assertThrows(BusinessException.class,
                () -> resolver.resolve(rule("DEPT_LEADER", null, "DENY", null), "zhangsan"));
        assertEquals("第 1 步审批人无法解析（部门负责人）", denied.getMessage());

        ApproverResolver.ResolvedApprovers transferred =
                resolver.resolve(rule("DEPT_LEADER", null, "TRANSFER", 4L), "zhangsan");
        assertEquals(List.of("lisi"), transferred.usernames());
        assertFalse(transferred.candidate());
    }

    @Test
    void allowSelfApprovalKeepsApplicantForUserAndRoleSources() {
        when(orgReadRepository.findEnabledUsernameById(3L)).thenReturn(Optional.of("zhangsan"));

        ApproverResolver.ResolvedApprovers user =
                resolver.resolve(rule("USER", 3L, "ALLOW", null), "zhangsan");
        assertEquals(List.of("zhangsan"), user.usernames());

        when(orgReadRepository.countAliveRole(825L)).thenReturn(1);
        when(orgReadRepository.listRoleMemberUsernames(825L)).thenReturn(List.of("zhangsan"));
        ApproverResolver.ResolvedApprovers role =
                resolver.resolve(rule("ROLE", 825L, "ALLOW", null), "zhangsan");
        assertEquals(List.of("zhangsan"), role.usernames());
        assertFalse(role.candidate());
    }

    @Test
    void roleWithApplicantAndOthersDeniesSelfButKeepsOtherCandidates() {
        when(orgReadRepository.countAliveRole(821L)).thenReturn(1);
        when(orgReadRepository.listRoleMemberUsernames(821L)).thenReturn(List.of("lisi", "zhangsan", "eve"));

        ApproverResolver.ResolvedApprovers resolved =
                resolver.resolve(rule("ROLE", 821L, "TRANSFER", 9L), "lisi");

        assertTrue(resolved.candidate());
        assertEquals(List.of("zhangsan", "eve"), resolved.usernames());
    }

    @Test
    void roleWithOnlyApplicantTransfersWhenConfigured() {
        when(orgReadRepository.countAliveRole(825L)).thenReturn(1);
        when(orgReadRepository.listRoleMemberUsernames(825L)).thenReturn(List.of("zhangsan"));
        when(orgReadRepository.findEnabledUsernameById(4L)).thenReturn(Optional.of("lisi"));

        ApproverResolver.ResolvedApprovers resolved =
                resolver.resolve(rule("ROLE", 825L, "TRANSFER", 4L), "zhangsan");

        assertEquals(List.of("lisi"), resolved.usernames());
        assertFalse(resolved.candidate());
    }

    @Test
    void transferTargetMissingOrSelfFailsAsUnresolvable() {
        when(orgReadRepository.findEnabledUsernameById(3L)).thenReturn(Optional.of("zhangsan"));
        when(orgReadRepository.findEnabledUsernameById(4L)).thenReturn(Optional.empty());

        BusinessException missing = assertThrows(BusinessException.class,
                () -> resolver.resolve(rule("USER", 3L, "TRANSFER", 4L), "zhangsan"));
        assertEquals("第 1 步审批人无法解析（指定人员）", missing.getMessage());

        BusinessException self = assertThrows(BusinessException.class,
                () -> resolver.resolve(rule("USER", 3L, "TRANSFER", 3L), "zhangsan"));
        assertEquals("第 1 步审批人无法解析（指定人员）", self.getMessage());
    }

    @Test
    void legacySidecarWithoutPolicyKeepsDeptLeaderSelfReviewAndRoleExclusion() {
        orgLeaderIsApplicant();
        ApproverResolver.ResolvedApprovers leader =
                resolver.resolve(new ApproverSidecar.SidecarRule("first", "DEPT_LEADER", null, 1), "zhangsan");
        assertEquals(List.of("zhangsan"), leader.usernames());

        when(orgReadRepository.countAliveRole(825L)).thenReturn(1);
        when(orgReadRepository.listRoleMemberUsernames(825L)).thenReturn(List.of("zhangsan"));
        BusinessException role = assertThrows(BusinessException.class,
                () -> resolver.resolve(new ApproverSidecar.SidecarRule("first", "ROLE", 825L, 1), "zhangsan"));
        assertEquals("第 1 步审批人无法解析（角色）", role.getMessage());
    }

    private void orgLeaderIsApplicant() {
        SysUser initiator = new SysUser();
        initiator.setId(3L);
        initiator.setDeptId(801L);
        SysDept dept = new SysDept();
        dept.setId(801L);
        dept.setLeaderUserId(3L);
        when(orgReadRepository.findAliveUserByUsername("zhangsan")).thenReturn(Optional.of(initiator));
        when(orgReadRepository.findEnabledDeptById(801L)).thenReturn(Optional.of(dept));
        when(orgReadRepository.findEnabledUsernameById(3L)).thenReturn(Optional.of("zhangsan"));
    }

    private static ApproverSidecar.SidecarRule rule(String sourceType, Long targetId,
                                                    String mode, Long transferUser) {
        return new ApproverSidecar.SidecarRule("first", sourceType, targetId, 1, mode, transferUser);
    }

    private static ApproverSidecar.SidecarRule deptRule() {
        return new ApproverSidecar.SidecarRule("first", "DEPT_LEADER", null, 1);
    }
}
