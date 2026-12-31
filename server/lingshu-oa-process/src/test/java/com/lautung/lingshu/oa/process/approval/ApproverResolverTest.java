package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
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
                resolver.resolve(ApproverSidecar.SidecarRule.builder("first", "DEPT_LEADER", null, 1).build(), "zhangsan");
        assertEquals(List.of("zhangsan"), leader.usernames());

        when(orgReadRepository.countAliveRole(825L)).thenReturn(1);
        when(orgReadRepository.listRoleMemberUsernames(825L)).thenReturn(List.of("zhangsan"));
        BusinessException role = assertThrows(BusinessException.class,
                () -> resolver.resolve(ApproverSidecar.SidecarRule.builder("first", "ROLE", 825L, 1).build(), "zhangsan"));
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

    @Test
    void oldAndNewDeptLeaderResolveFromFrozenEmployeeOrganizationFields() {
        orgDeptLeader(801L, 3L, "zhangsan");
        orgDeptLeader(802L, 4L, "lisi");

        ApproverResolver.ResolvedApprovers oldLeader = resolver.resolve(
                rule("OLD_DEPT_LEADER", null, "DENY", null), "eve",
                snapshot(Map.of("employeeDeptId", "801", "newDeptId", "802")));
        assertFalse(oldLeader.candidate());
        assertEquals(List.of("zhangsan"), oldLeader.usernames());

        ApproverResolver.ResolvedApprovers newLeader = resolver.resolve(
                rule("NEW_DEPT_LEADER", null, "DENY", null), "eve",
                snapshot(Map.of("employeeDeptId", "801", "newDeptId", "802")));
        assertFalse(newLeader.candidate());
        assertEquals(List.of("lisi"), newLeader.usernames());
    }

    @Test
    void oldDeptLeaderFailsExplicitlyWhenSnapshotFieldIsMissingOrInvalid() {
        BusinessException missingSnapshot = assertThrows(BusinessException.class,
                () -> resolver.resolve(rule("OLD_DEPT_LEADER", null, "DENY", null), "eve"));
        assertEquals("第 1 步审批人无法解析（原部门负责人）", missingSnapshot.getMessage());

        BusinessException missingField = assertThrows(BusinessException.class,
                () -> resolver.resolve(rule("OLD_DEPT_LEADER", null, "DENY", null), "eve",
                        snapshot(Map.of("newDeptId", "802"))));
        assertEquals("第 1 步审批人无法解析（原部门负责人）", missingField.getMessage());

        BusinessException invalidField = assertThrows(BusinessException.class,
                () -> resolver.resolve(rule("NEW_DEPT_LEADER", null, "DENY", null), "eve",
                        snapshot(Map.of("newDeptId", "not-a-dept"))));
        assertEquals("第 1 步审批人无法解析（目标部门负责人）", invalidField.getMessage());

        when(orgReadRepository.findEnabledDeptById(801L)).thenReturn(Optional.empty());
        BusinessException missingDept = assertThrows(BusinessException.class,
                () -> resolver.resolve(rule("OLD_DEPT_LEADER", null, "DENY", null), "eve",
                        snapshot(Map.of("employeeDeptId", "801"))));
        assertEquals("第 1 步审批人无法解析（原部门负责人）", missingDept.getMessage());
    }

    @Test
    void oldDeptLeaderAppliesNodeSelfApprovalPolicy() {
        orgDeptLeader(801L, 3L, "zhangsan");
        ConditionSnapshot snapshot = snapshot(Map.of("employeeDeptId", "801"));

        BusinessException denied = assertThrows(BusinessException.class,
                () -> resolver.resolve(rule("OLD_DEPT_LEADER", null, "DENY", null), "zhangsan",
                        snapshot));
        assertEquals("第 1 步审批人无法解析（原部门负责人）", denied.getMessage());

        ApproverResolver.ResolvedApprovers allowed = resolver.resolve(
                rule("OLD_DEPT_LEADER", null, "ALLOW", null), "zhangsan", snapshot);
        assertEquals(List.of("zhangsan"), allowed.usernames());
    }

    @Test
    void organizationShortageActivatesConfiguredBackupAndRecordsReason() {
        // 主审批人指定人员已停用 → 组织缺员，启用备用审批人。
        when(orgReadRepository.findEnabledUsernameById(3L)).thenReturn(Optional.empty());
        when(orgReadRepository.findEnabledUsernameById(4L)).thenReturn(Optional.of("lisi"));

        ApproverResolver.ResolvedApprovers resolved =
                resolver.resolve(ruleWithBackup("USER", 3L, "DENY", null, "USER", 4L), "alice");

        assertEquals(List.of("lisi"), resolved.usernames());
        assertFalse(resolved.candidate());
        assertTrue(resolved.backupUsed());
        assertEquals("指定人员不存在或已停用", resolved.backupReason());

        // 主审批人角色没有启用成员 → 组织缺员，启用备用审批人。
        when(orgReadRepository.countAliveRole(821L)).thenReturn(1);
        when(orgReadRepository.listRoleMemberUsernames(821L)).thenReturn(List.of());
        when(orgReadRepository.findEnabledUsernameById(5L)).thenReturn(Optional.of("eve"));
        ApproverResolver.ResolvedApprovers roleBackup = resolver.resolve(
                ruleWithBackup("ROLE", 821L, "DENY", null, "USER", 5L), "alice");
        assertEquals(List.of("eve"), roleBackup.usernames());
        assertTrue(roleBackup.backupUsed());
        assertEquals("没有启用成员", roleBackup.backupReason());
    }

    @Test
    void selfApprovalExclusionAloneNeverActivatesBackup() {
        // 角色仅申请人：仅因排除申请人而无人 → 按自审策略处理，不启用备用人。
        when(orgReadRepository.countAliveRole(825L)).thenReturn(1);
        when(orgReadRepository.listRoleMemberUsernames(825L)).thenReturn(List.of("zhangsan"));
        when(orgReadRepository.findEnabledUsernameById(4L)).thenReturn(Optional.of("lisi"));
        when(orgReadRepository.findEnabledUsernameById(5L)).thenReturn(Optional.of("eve"));

        BusinessException denied = assertThrows(BusinessException.class,
                () -> resolver.resolve(
                        ruleWithBackup("ROLE", 825L, "DENY", null, "USER", 4L), "zhangsan"));
        assertEquals("第 1 步审批人无法解析（角色）", denied.getMessage());

        ApproverResolver.ResolvedApprovers allowed = resolver.resolve(
                ruleWithBackup("ROLE", 825L, "ALLOW", null, "USER", 4L), "zhangsan");
        assertEquals(List.of("zhangsan"), allowed.usernames());
        assertFalse(allowed.backupUsed());

        ApproverResolver.ResolvedApprovers transferred = resolver.resolve(
                ruleWithBackup("ROLE", 825L, "TRANSFER", 5L, "USER", 4L), "zhangsan");
        assertEquals(List.of("eve"), transferred.usernames());
        assertFalse(transferred.backupUsed());
    }

    @Test
    void backupApproverAlsoObeysSelfApprovalPolicy() {
        when(orgReadRepository.findEnabledUsernameById(3L)).thenReturn(Optional.empty());
        when(orgReadRepository.findEnabledUsernameById(4L)).thenReturn(Optional.of("zhangsan"));
        when(orgReadRepository.findEnabledUsernameById(5L)).thenReturn(Optional.of("lisi"));

        BusinessException denied = assertThrows(BusinessException.class,
                () -> resolver.resolve(
                        ruleWithBackup("USER", 3L, "DENY", null, "USER", 4L), "zhangsan"));
        assertEquals("第 1 步审批人无法解析（备用审批人：指定人员）", denied.getMessage());

        ApproverResolver.ResolvedApprovers allowed = resolver.resolve(
                ruleWithBackup("USER", 3L, "ALLOW", null, "USER", 4L), "zhangsan");
        assertEquals(List.of("zhangsan"), allowed.usernames());
        assertTrue(allowed.backupUsed());

        ApproverResolver.ResolvedApprovers transferred = resolver.resolve(
                ruleWithBackup("USER", 3L, "TRANSFER", 5L, "USER", 4L), "zhangsan");
        assertEquals(List.of("lisi"), transferred.usernames());
        assertTrue(transferred.backupUsed());
        assertEquals("指定人员不存在或已停用", transferred.backupReason());
    }

    @Test
    void invalidBackupApproverFailsWithNodeLocatedMessage() {
        when(orgReadRepository.findEnabledUsernameById(3L)).thenReturn(Optional.empty());
        when(orgReadRepository.findEnabledUsernameById(4L)).thenReturn(Optional.empty());

        BusinessException failed = assertThrows(BusinessException.class,
                () -> resolver.resolve(
                        ruleWithBackup("USER", 3L, "DENY", null, "USER", 4L), "alice"));
        assertEquals("第 1 步审批人无法解析（备用审批人：指定人员）", failed.getMessage());

        // 修复备用审批人（重新启用）后重试成功。
        when(orgReadRepository.findEnabledUsernameById(4L)).thenReturn(Optional.of("lisi"));
        ApproverResolver.ResolvedApprovers fixed = resolver.resolve(
                ruleWithBackup("USER", 3L, "DENY", null, "USER", 4L), "alice");
        assertEquals(List.of("lisi"), fixed.usernames());
        assertTrue(fixed.backupUsed());
    }

    @Test
    void shortageWithoutBackupKeepsLegacyFailureMessage() {
        when(orgReadRepository.findEnabledUsernameById(3L)).thenReturn(Optional.empty());

        BusinessException failure = assertThrows(BusinessException.class,
                () -> resolver.resolve(rule("USER", 3L, "DENY", null), "lisi"));
        assertEquals("第 1 步审批人无法解析（指定人员）", failure.getMessage());
    }

    private void orgDeptLeader(long deptId, long leaderUserId, String leaderUsername) {
        SysDept dept = new SysDept();
        dept.setId(deptId);
        dept.setLeaderUserId(leaderUserId);
        when(orgReadRepository.findEnabledDeptById(deptId)).thenReturn(Optional.of(dept));
        when(orgReadRepository.findEnabledUsernameById(leaderUserId))
                .thenReturn(Optional.of(leaderUsername));
    }

    private static ConditionSnapshot snapshot(Map<String, String> deptValues) {
        Map<String, ConditionSnapshot.Field> fields = new java.util.LinkedHashMap<>();
        deptValues.forEach((field, value) -> fields.put(field, new ConditionSnapshot.Field(
                field, field, ConditionFieldType.DEPT, value)));
        return new ConditionSnapshot(fields);
    }

    private static ApproverSidecar.SidecarRule rule(String sourceType, Long targetId,
                                                    String mode, Long transferUser) {
        return ApproverSidecar.SidecarRule.builder("first", sourceType, targetId, 1).selfApproval(mode, transferUser).build();
    }

    private static ApproverSidecar.SidecarRule ruleWithBackup(
            String sourceType, Long targetId, String mode, Long transferUser,
            String backupSourceType, Long backupTargetId) {
        return ApproverSidecar.SidecarRule.builder("first", sourceType, targetId, 1).selfApproval(mode, transferUser).approvalMode(null).nodeName(null).backupApprover(backupSourceType, backupTargetId).build();
    }

    private static ApproverSidecar.SidecarRule deptRule() {
        return ApproverSidecar.SidecarRule.builder("first", "DEPT_LEADER", null, 1).build();
    }
}
