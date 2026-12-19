package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

    private static ApproverSidecar.SidecarRule deptRule() {
        return new ApproverSidecar.SidecarRule("first", "DEPT_LEADER", null, 1);
    }
}
