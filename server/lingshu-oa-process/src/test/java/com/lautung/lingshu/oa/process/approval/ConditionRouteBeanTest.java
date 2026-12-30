package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.process.condition.ConditionRecordRecorder;
import com.lautung.lingshu.oa.process.design.condition.ConditionDecisionEngine;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import org.flowable.engine.delegate.DelegateExecution;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 排他网关多分支求值缓存（review #587）：同 execution + 条件节点只读 sidecar/快照、决策并写记录一次。 */
class ConditionRouteBeanTest {

    private static final ConditionNodeRules RULES = new ConditionNodeRules(
            "cond_1", "金额分流",
            List.of(
                    new ConditionNodeRules.ConditionBranch("branch_1", "大额",
                            List.of(new ConditionNodeRules.ConditionGroup(List.of(
                                    new ConditionNodeRules.ConditionRule("amount", "GT", "5000", ""))))),
                    new ConditionNodeRules.ConditionBranch("branch_2", "特大批",
                            List.of(new ConditionNodeRules.ConditionGroup(List.of(
                                    new ConditionNodeRules.ConditionRule("amount", "GT", "10000", "")))))),
            "cond_1_default");

    private static final String SNAPSHOT_JSON = new ConditionSnapshot(Map.of(
            "amount", new ConditionSnapshot.Field(
                    "amount", "报销金额", ConditionFieldType.AMOUNT, "6000"))).toJson();

    private static DelegateExecution executionWithSnapshot(String snapshotJson) {
        DelegateExecution execution = mock(DelegateExecution.class);
        Map<String, Object> localVariables = new HashMap<>();
        when(execution.getProcessDefinitionId()).thenReturn("def-1");
        when(execution.getProcessInstanceBusinessKey()).thenReturn("88");
        when(execution.getVariable(ConditionSnapshot.ENGINE_VARIABLE)).thenReturn(snapshotJson);
        when(execution.getVariableLocal(anyString())).thenAnswer(
                invocation -> localVariables.get(invocation.getArgument(0)));
        doAnswer(invocation -> {
            localVariables.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(execution).setVariableLocal(anyString(), any());
        return execution;
    }

    @Test
    void multiBranchGatewayReadsSidecarAndRecordsDecisionOnlyOncePerExecution() {
        ConditionSidecarReader reader = mock(ConditionSidecarReader.class);
        ConditionRecordRecorder recorder = mock(ConditionRecordRecorder.class);
        when(reader.frozenRule("def-1", "cond_1")).thenReturn(Optional.of(RULES));
        DelegateExecution execution = executionWithSnapshot(SNAPSHOT_JSON);
        ConditionRouteBean bean = new ConditionRouteBean(reader, recorder);

        assertTrue(bean.isSelected(execution, "cond_1", "branch_1"));
        assertFalse(bean.isSelected(execution, "cond_1", "branch_2"));
        assertFalse(bean.isSelected(execution, "cond_1", "cond_1_default"));

        verify(reader, times(1)).frozenRule("def-1", "cond_1");
        verify(execution, times(1)).getVariable(ConditionSnapshot.ENGINE_VARIABLE);
        verify(recorder, times(1)).record(
                eq("88"), eq(RULES), any(ConditionSnapshot.class),
                any(ConditionDecisionEngine.Decision.class));
    }

    @Test
    void failedEvaluationIsNotCachedAndKeepsBlocking() {
        ConditionSidecarReader reader = mock(ConditionSidecarReader.class);
        ConditionRecordRecorder recorder = mock(ConditionRecordRecorder.class);
        when(reader.frozenRule("def-1", "cond_1")).thenReturn(Optional.of(RULES));
        DelegateExecution execution = executionWithSnapshot("{\"version\":1,\"fields\":{}}");
        ConditionRouteBean bean = new ConditionRouteBean(reader, recorder);

        BusinessException first = assertThrows(BusinessException.class,
                () -> bean.isSelected(execution, "cond_1", "branch_1"));
        BusinessException second = assertThrows(BusinessException.class,
                () -> bean.isSelected(execution, "cond_1", "branch_1"));

        assertEquals(201, first.getCode());
        assertEquals(201, second.getCode());
        verify(reader, times(2)).frozenRule("def-1", "cond_1");
        verify(recorder, never()).record(any(), any(), any(), any());
    }
}
